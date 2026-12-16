package studio.earth.filament;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.util.Log;
import org.json.*;
import java.nio.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static android.opengl.GLES30.*;

final class GodotWorld {
    static final float[] SCALES={1,1,.90f,.82f,.76f,.72f,.68f};
    final ConcurrentLinkedQueue<Runnable> queue=new ConcurrentLinkedQueue<>();
    final ExecutorService loader=Executors.newFixedThreadPool(3),tileWorkers=Executors.newFixedThreadPool(8);
    final Map<String,GlImage> textures=new HashMap<>();
    final Map<String,Object> bindings=new HashMap<>(),uniforms=new HashMap<>();
    final ArrayList<GlImage> retiring=new ArrayList<>();
    final GodotTerrainAtlas near,orbit; final GodotCloudAtlas cloudAtlas;
    final EarthImages images; EarthState state,weatherUpdate; volatile boolean closed;
    final TerrainBounds groundBounds=new TerrainBounds();
    boolean baseReady,cloudRestored,cloudBusy,marbleBusy,weatherLoading,refreshWeather=true;
    volatile String desiredMarble="";
    String weatherPlace="";
    double placeLat=Double.NaN,placeLon;
    Locale placeLocale;
    long nextPlace;
    int placeGeneration;
    void resolvePlace(){
        Locale locale=Locale.getDefault();
        double lat=state.myLat,lon=state.myLon;
        long now=SystemClock.elapsedRealtime();
        if(lat!=placeLat||lon!=placeLon||!locale.equals(placeLocale)){
            placeLat=lat;placeLon=lon;placeLocale=locale;weatherPlace="";nextPlace=0;
        }
        if(!weatherPlace.isEmpty()||now<nextPlace)return;
        nextPlace=now+300000;
        int generation=++placeGeneration;
        boolean offline=images.cacheOnly;
        loader.submit(()->{
            String name=WeatherPlace.lookup(images.context,lat,lon,locale,offline);
            enqueue(()->{if(!closed&&generation==placeGeneration)weatherPlace=name;});
        });
    }
    String loadedMarble="",focus="",failure;
    GlImage pendingMarble; int[] marbleWindow=new int[2]; int width,height,maxAtlas;
    long orbitalBudget=36L*1024*1024,retryMarble,lastPlan;double lastAspect,nextCloud,nextWeather;double[][] planned;
    GlImage pendingDay,pendingStars;
    int activeMaterial=-1;
    volatile int materialRequest;
    boolean materialLoading,geographyReady;
    long materialRetryAt;
    GodotWorld(Context c,EarthState initial,boolean usesAirCache){
        images=new EarthImages(c);state=initial;
        int[] maximum=new int[1];glGetIntegerv(GL_MAX_TEXTURE_SIZE,maximum,0);maxAtlas=Math.min(8192,maximum[0]);
        near=new GodotTerrainAtlas(this,false,tileWorkers);orbit=new GodotTerrainAtlas(this,true,tileWorkers);
        cloudAtlas=new GodotCloudAtlas(this,c);
        loader.submit(()->{try{
            byte[] solar=EarthImages.bytes(c.getAssets().open("solar-transmission.bin"));
            ByteBuffer scattering=usesAirCache?AirCache.readLookup(c):null;
            groundBounds.loadBundled(c.getAssets().open("terrain-bounds-v1.bin"));
            ByteBuffer values=allocate(solar.length);values.put(solar).flip();
            onRender(()->{
                GlImage t=new GlImage(512,TerrainBounds.SOLAR_ROWS+TerrainBounds.ROWS,1,1,GL_RGBA16F);
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,512,128,GL_RGBA,GL_HALF_FLOAT,values);
                groundBounds.upload(t);
                textures.put("solar",t);set("solar",t);
                if(scattering!=null)textures.put("airScattering",AirCache.uploadLookup(scattering));
            });
            images.landTiles=EarthImages.bytes(c.getAssets().open("land-tiles.bin"));
            // Global lights, coastline, global relief and the Everest inset share a sampler.
            // One inflate pass, two half-width layers. Reuse the strip buffers only after
            // onRender returns. No sampler is used by the world until baseReady.
            final int rows=512;
            ByteBuffer left=allocate(2048*rows*4),right=allocate(2048*rows*4);
            byte[] line=new byte[4096*4];
            try(DataInputStream in=openGzip(c,"geography.bin")){
                for(int y=0;y<2048;y+=rows){
                    left.clear();right.clear();
                    for(int n=0;n<rows;n++){
                        in.readFully(line);left.put(line,0,8192);right.put(line,8192,8192);
                    }
                    left.flip();right.flip();final int offset=y;
                    onRender(()->{
                        GlImage t=offset==0?make("lights",2048,2048,3,GL_RGBA8):textures.get("lights");
                        t.raw(0,offset,rows,left);t.raw(1,offset,rows,right);
                    });
                }
            }
            byte[] raw=new byte[4096],depths=new byte[4096];
            try(DataInputStream in=openGzip(c,"everest.bin");DataInputStream ocean=openGzip(c,"ocean-depth.bin")){
                for(int y=0;y<2048;y+=rows){
                    left.clear();
                    for(int n=0;n<rows;n++){
                        in.readFully(raw);ocean.readFully(depths);
                        for(int x=0;x<2048;x++)
                            left.put(depths[x]).put(depths[2048+x]).put(raw[2*x]).put(raw[2*x+1]);
                    }
                    left.flip();final int offset=y;
                    onRender(()->{
                        GlImage t=textures.get("lights");
                        t.raw(2,offset,rows,left);
                        if(offset+rows==2048)t.mip();
                    });
                }
            }
            onRender(()->{geographyReady=true;requestMaterial();});
            cloudAtlas.rebuild();
            enqueue(()->cloudRestored=true);
        }catch(Exception e){enqueue(()->failure=e.toString());}});
    }
    static DataInputStream openGzip(Context c,String name)throws IOException{
        return new DataInputStream(new java.util.zip.GZIPInputStream(c.getAssets().open(name),32768));
    }
    static ByteBuffer allocate(int n){return ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());}

    // Distinguish small atlas jobs from whole textures and material swaps.
    interface TileUpload extends Runnable {}
    volatile Runnable uploadWake;
    void enqueue(Runnable task){
        queue.add(task);
        Runnable wake=uploadWake;
        if(wake!=null)wake.run();
    }
    void drainUploads(boolean still){
        if(geographyReady)requestMaterial();
        long deadline=System.nanoTime()+(baseReady&&!still?2_000_000L:12_000_000L);
        for(int i=0;i<48;i++){
            Runnable task=queue.poll();
            if(task==null)return;
            task.run();
            long end=System.nanoTime();
            if(end>=deadline){
                // A driver can wait for the preceding draw on the first atlas write.
                // Allow one short batch on the now-writable texture, never a second
                // whole-texture upload. The next iteration still checks the budget.
                if(i!=0||still||!baseReady||!(task instanceof TileUpload))return;
                deadline=end+1_000_000L;
            }
            if(i>=23&&!(task instanceof TileUpload))return;
            if(task instanceof TileUpload&&!(queue.peek() instanceof TileUpload))return;
        }
    }

    void set(String name,GlImage image){bindings.put(name,image==null?new int[]{0,1,1,1,5}:image.descriptor());}
    void set(String name,float... v){uniforms.put(name,v.length==1?v[0]:v);}
    void vec(String name,double[] v,double k){set(name,(float)(v[0]*k),(float)(v[1]*k),(float)(v[2]*k));}
    void retire(GlImage texture){retiring.add(texture);}
    GlImage make(String name,int w,int h,int layers,int format){
        int levels=32-Integer.numberOfLeadingZeros(Math.max(w,h));
        GlImage t=new GlImage(w,h,layers,levels,format);
        textures.put(name,t);set(name,t);return t;
    }
    void onRender(Runnable task)throws InterruptedException{
        CountDownLatch latch=new CountDownLatch(1);
        enqueue(()->{try{if(!closed)task.run();}finally{latch.countDown();}});latch.await();
    }
    void requestMaterial(){
        if(materialLoading||activeMaterial==state.materialLevel||SystemClock.elapsedRealtime()<materialRetryAt)return;
        final int level=state.materialLevel;
        final int request=++materialRequest;
        materialLoading=true;
        loader.submit(()->{
            try{
                for(String asset:new String[]{"globe","sky"}){
                    boolean sky=asset.equals("sky");
                    int width=sky?2048:4096, layers=sky?33:4;
                    int skip=0,bytes=0;
                    for(int m=0;m<10;m++){
                        int size=(width>>m)*(2048>>m)/2;
                        if(m<level)skip+=size;else bytes+=size;
                    }
                    for(int i=0;i<layers;i++){
                        if(closed||request!=materialRequest)return;
                        byte[] data=new byte[bytes];
                        try(DataInputStream in=new DataInputStream(images.context.getAssets().open(asset+"/"+i+".etc"))){
                            int remaining=skip;
                            while(remaining>0){
                                int n=in.skipBytes(remaining);
                                if(n==0){in.readByte();n=1;}
                                remaining-=n;
                            }
                            in.readFully(data);
                        }
                        int layer=i;
                        onRender(()->{
                            if(request!=materialRequest)return;
                            if(layer==0){
                                GlImage map=new GlImage(width>>level,2048>>level,layers,10-level,GL_COMPRESSED_SRGB8_ETC2);
                                if(sky)pendingStars=map;else pendingDay=map;
                            }
                            uploadEtc(sky?pendingStars:pendingDay,layer,data,10-level);
                        });
                    }
                }
                onRender(()->{
                    if(request!=materialRequest||state.materialLevel!=level)return;
                    replaceMaterial("day",pendingDay);
                    replaceMaterial("stars",pendingStars);
                    pendingDay=pendingStars=null;
                    activeMaterial=level;baseReady=true;failure=null;
                });
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
            catch(IOException e){
                enqueue(()->{
                    if(request!=materialRequest)return;
                    if(!baseReady)failure=e.toString();
                    materialRetryAt=SystemClock.elapsedRealtime()+2000;
                    Log.w("EarthGodot","Loading globe and sky textures",e);
                });
            }finally{
                enqueue(()->{
                    if(request!=materialRequest)return;
                    clearPendingMaterial();etcScratch=null;materialLoading=false;
                });
            }
        });
    }
    void replaceMaterial(String name,GlImage texture){
        GlImage previous=textures.put(name,texture);set(name,texture);
        if(previous!=null)retire(previous);
    }
    void clearPendingMaterial(){
        if(pendingDay!=null)pendingDay.close();
        if(pendingStars!=null)pendingStars.close();
        pendingDay=pendingStars=null;
    }
    // Material uploads run serially on the GL thread and use client memory.
    private ByteBuffer etcScratch;
    void uploadEtc(GlImage texture,int layer,byte[] data,int levels){
        texture.bind();
        if(etcScratch==null||etcScratch.capacity()<data.length)etcScratch=allocate(data.length);
        ByteBuffer buf=etcScratch;buf.clear();buf.put(data).flip();
        int offset=0;
        for(int m=0;m<levels;m++){
            int width=texture.w>>m,height=texture.h>>m,bytes=width*height/2;buf.position(offset);
            glCompressedTexSubImage3D(texture.target,m,0,0,layer,width,height,1,texture.format,bytes,buf);
            offset+=bytes;
        }
    }
    void label(Bitmap b){
        GlImage t=new GlImage(b.getWidth(),b.getHeight(),1,1,GL_SRGB8_ALPHA8);t.bitmap(0,0,b);
        GlImage old=textures.put("label",t);set("label",t);if(old!=null)retire(old);
    }
    void windows(double now,double[][] basis){
        if(state.moonView){
            near.update(null);orbit.update(null);desiredMarble="";planned=null;
            return;
        }
        long tick=SystemClock.elapsedRealtime();near.pump(tick);orbit.pump(tick);
        if(tick-lastPlan<160)return;lastPlan=tick;
        double aspect=(double)width/height;
        double km=state.km;
        basis=TerrainPlan.imageryBasis(km,basis);
        if(planned!=null&&lastAspect==aspect){
            double delta=0,rotation=0;for(int i=0;i<4;i++)for(int k=0;k<3;k++){
                double d=planned[i][k]-basis[i][k];if(i==0)delta+=d*d;else rotation+=d*d;}
            boolean retryWindow=!marbleBusy&&!desiredMarble.isEmpty()&&!desiredMarble.equals(loadedMarble)&&tick>=retryMarble;
            if(!retryWindow&&delta<Math.pow(EarthState.clamp(Math.max(TerrainPlan.MIN_IMAGERY_HEIGHT,km)*.0004,.002,.06),2)&&rotation<1e-8)return;
        }
        planned=basis;lastAspect=aspect;
        int old=orbit.plan==null?0:orbit.plan.level;
        orbit.update(km>=105&&km<=1200?new TerrainPlan(true,TerrainPlan.orbitalLevel(km,old),km,basis,aspect,images,orbitalBudget,maxAtlas):null);
        near.update(km<=180?TerrainPlan.nearPlan(km,state.lat,basis,aspect,images,orbitalBudget,maxAtlas):null);
        // Derive coverage from rays across the screen, including the visible horizon.
        double lo=1e10,hi=-lo,top=lo,bottom=hi,ref=state.longitude(now)/360.+.5;
        for(int row=0;row<=4;row++)for(int col=0;col<=4;col++){
            double[] d=EarthState.sum(basis[1],1,basis[2],(col*.5-1)*.435*width/height);
            d=EarthState.sum(d,1,basis[3],(row*.5-1)*.435);double norm=Math.sqrt(EarthState.dot(d,d));for(int i=0;i<3;i++)d[i]/=norm;
            double a=-EarthState.dot(basis[0],d),disc=a*a-EarthState.dot(basis[0],basis[0])+EarthState.R*EarthState.R;
            if(a<0||disc<0)continue; double[] p=EarthState.sum(basis[0],1,d,a-Math.sqrt(disc));
            double u=ref+Math.IEEEremainder(.5+Math.atan2(-p[0],p[2])/(2*Math.PI)-ref,1);
            double v=.5-Math.asin(EarthState.clamp(p[1]/EarthState.R,-1,1))/Math.PI;
            lo=Math.min(lo,u);hi=Math.max(hi,u);top=Math.min(top,v);bottom=Math.max(bottom,v);
        }
        if(lo>hi||state.km>1000){desiredMarble="";return;}
        int mx=(int)Math.floor((lo+hi)*20-.5),my=(int)EarthState.clamp(Math.floor((top+bottom)*10-.5),0,18);
        desiredMarble=mx+":"+my;
        if(!marbleBusy&&!desiredMarble.equals(loadedMarble)&&tick>=retryMarble)loadMarble(mx,my);
    }
    void loadMarble(int mx,int my){
        String key=desiredMarble;marbleBusy=true;
        loader.execute(()->{try{
            for(int i=0;i<4&&!closed;i++){
                if(!key.equals(desiredMarble))return;
                final int index=i;ByteBuffer data=images.marble(Math.floorMod(mx+i%2,40),my+i/2);
                if(!key.equals(desiredMarble))return;
                onRender(()->{
                    if(index==0)pendingMarble=new GlImage(2048,2048,4,12,GL_SRGB8_ALPHA8);
                    pendingMarble.raw(index,0,2048,data);
                });
            }
            onRender(()->{if(key.equals(desiredMarble)){
                pendingMarble.mip();set("marbleDay",pendingMarble);
                GlImage old=textures.put("marbleDay",pendingMarble);if(old!=null)retire(old);
                marbleWindow=new int[]{mx,my};loadedMarble=key;
            }else pendingMarble.close();pendingMarble=null;});
        }catch(Exception e){Log.w("EarthFilament","Blue Marble",e);}
        finally{enqueue(()->{marbleBusy=false;planned=null;retryMarble=key.equals(desiredMarble)?SystemClock.elapsedRealtime()+250:0;
            if(!closed&&pendingMarble!=null){pendingMarble.close();pendingMarble=null;}
        });}});
    }
    boolean ready(){return baseReady&&activeMaterial==state.materialLevel&&(!state.clouds||cloudRestored)&&
        (!weatherLoading||!state.weatherOn||!state.location||state.hasWeather())&&
        (desiredMarble.isEmpty()||state.km>=850||desiredMarble.equals(loadedMarble))&&near.ready()&&orbit.ready();}

    void draw(double now,boolean still){
        if(!baseReady)return;
        double[][] b=state.basis(now); windows(now,b);
        set("terrainRate",(float)(4 >> state.materialLevel));set("clearance",(float)state.km);set("moonView",state.moonView?1f:0f);
        set("useGroundBounds",1f);
        set("waterQuality",state.waterEffects?state.waterLevel():-1);
        set("caustics",state.causticLevel());
        set("sidereal",(float)state.sidereal(now));set("snapshot",still?1:0);set("cloudBudget",state.selectedCloudQuality().budget);
        if(!images.cacheOnly&&state.clouds&&cloudRestored&&!cloudBusy&&now>=nextCloud){nextCloud=now+3600;cloudBusy=true;loader.submit(()->{try{String old=cloudAtlas.signature();images.clouds(true).recycle();SatelliteClouds.refresh(images.context);if(!old.equals(cloudAtlas.signature()))cloudAtlas.rebuild();}catch(Exception e){Log.w("EarthFilament","Clouds",e);}finally{enqueue(()->cloudBusy=false);}});}
        if(refreshWeather&&!images.cacheOnly&&!weatherLoading&&state.weatherOn&&state.location&&now>=nextWeather){
            nextWeather=now+900;weatherLoading=true;EarthState reading=EarthState.read(state.json());
            loader.submit(()->{try{WeatherLabel.refresh(images.context,reading);enqueue(()->{
                if(!closed&&state.weatherOn&&state.myLat==reading.myLat&&state.myLon==reading.myLon){
                    state.copyWeather(reading);weatherUpdate=reading;
                }
            });}catch(Exception e){Log.w("EarthFilament","Weather refresh",e);}
            finally{enqueue(()->weatherLoading=false);}});
        }
        vec("eye",b[0],1);vec("fwd",b[1],1);vec("right",b[2],.435*width/height);vec("up",b[3],.435);vec("sun",state.sun(now),1);
        double[] lunar=state.moon(now);
        vec("moon",lunar,1);
        vec("moonEye",EarthState.sum(b[0],1,lunar,-1),1);
        vec("marker",EarthState.dir(state.myLon,state.myLat),1);set("markerSize",state.location?(float)Math.max(.00001,state.km*.435/6371/height*11):0f);
        set("options",state.clouds&&cloudRestored?1f:0f,state.volume&&!state.moonView?1f:0f,state.shadows?1f:0f,(float)(now%8192));
        double mix=EarthState.clamp((850-state.km)/400,0,1);
        set("marble",(float)marbleWindow[0],(float)marbleWindow[1],desiredMarble.isEmpty()||loadedMarble.isEmpty()?0f:(float)(mix*mix*(3-2*mix)),0f);
        double[] marker=EarthState.dir(state.myLon,state.myLat);
        double[] rel=EarthState.sum(marker,EarthState.R,b[0],-1);
        double depth=EarthState.dot(rel,b[1]);
        boolean hasWeather=state.weatherOn&&state.hasWeather();
        if(state.location){
            if(hasWeather)resolvePlace();
            String labelKey=hasWeather?Math.round(state.temp)+":"+state.weather+":"+weatherPlace:"marker";
            if(!labelKey.equals(focus)){label(WeatherLabel.create(state,weatherPlace));focus=labelKey;}
        }
        if(state.location&&hasWeather&&depth>0&&EarthState.dot(marker,b[0])>EarthState.R){
            float sx=(float)(EarthState.dot(rel,b[2])/depth/.435*height/width);
            float sy=(float)(EarthState.dot(rel,b[3])/depth/.435);
            float unitsPerPixel=Math.min(.52f/168f,220f/(168f*width))*2.8f;
            float labelWidth=unitsPerPixel*WeatherLabel.WIDTH;
            float lh=unitsPerPixel*WeatherLabel.ROW_HEIGHT*width/height;
            // Anchor the enlarged weather row by its lower edge above the marker.
            float markerGap=lh*.175f;
            set("labelRect",sx,sy+markerGap+lh*.5f,labelWidth,lh);
        }else set("labelRect",0f,0f,0f,0f);

    }
    boolean orbitalView(){
        // Above this distance every terrain pixel spans more than the largest
        // animated wave. Use the general shader on unusually large viewports.
        return (state.moonView||state.km>=3000) && height<=8192 && width<=4L*height;
    }
    String packet(float scale,boolean capture,int divisor,boolean still,boolean bench,boolean legacyDepth) throws JSONException{
        JSONObject pkt=new JSONObject();
        pkt.put("orbital",orbitalView());
        if(legacyDepth)pkt.put("legacyDepth",true);
        pkt.put("textures",new JSONObject(bindings));pkt.put("uniforms",new JSONObject(uniforms));
        pkt.put("bench",bench);pkt.put("still",still);pkt.put("maxTexture",maxAtlas);pkt.put("orbitRevision",orbit.revision);pkt.put("terrainRevision",near.revision);pkt.put("cloudDivisor",divisor);pkt.put("revision",near.revision+":"+cloudAtlas.revision);pkt.put("scale",scale);pkt.put("capture",capture);bindings.clear();uniforms.clear();
        return pkt.toString();
    }
    void close(){
        closed=true;uploadWake=null;materialRequest++;clearPendingMaterial();loader.shutdownNow();tileWorkers.shutdownNow();near.clear();orbit.clear();
        for(GlImage t:textures.values())t.close();
        for(GlImage t:retiring)t.close();retiring.clear();queue.clear();
        if(pendingMarble!=null)pendingMarble.close();
    }
}
