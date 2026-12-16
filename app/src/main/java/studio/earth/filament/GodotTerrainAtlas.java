package studio.earth.filament;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

// Resident geographic pages are independent of screen direction. The page table maps
// a Mercator tile to one aligned square in the atlas, including its own texel scale.
final class GodotTerrainAtlas {
    final GodotWorld earth; final boolean orbital; final String prefix;
    final ExecutorService workers; 
    // Each plan is fully constructed before publication and read-only thereafter.
    volatile TerrainPlan plan;
    volatile int epoch;
    int width,inFlightBytes;
    ByteBuffer index;
    byte[] emptyIndex;
    final Map<Long,Slot> residents=new HashMap<>();
    final Set<Long> loading=new HashSet<>();
    final Map<Long,Long> retry=new HashMap<>();
    final ArrayList<TerrainPlan.Page> order=new ArrayList<>();
    final TreeMap<Integer,TreeSet<Long>> free=new TreeMap<>();
    GlImage image,dem,table;
    int dimension,mw,mh,cursor,revision; long nextScan,nextPublish;boolean dirty,reported;
    static final class Slot {
        final int x,y,side; Slot(int x,int y,int side){this.x=x;this.y=y;this.side=side;}
    }
    GodotTerrainAtlas(GodotWorld r,boolean orbital,ExecutorService workers){
        earth=r;this.orbital=orbital;this.workers=workers;prefix=orbital?"orbit":"near";
    }
    GlImage tex(int w,int h,int format){return new GlImage(w,h,1,1,format);}
    void clear(){
        epoch++;inFlightBytes=0;revision++;loading.clear();residents.clear();order.clear();retry.clear();free.clear();cursor=0;plan=null;
        earth.set(prefix+"Grid",0f,0f,0f,1f);
        for(String name:orbital?new String[]{"orbitMap","orbitImage"}:new String[]{"nearMap","nearImage","dem"})
            {
                earth.set(name,(GlImage)null);
            }
        for(GlImage t:new GlImage[]{image,dem,table})if(t!=null)earth.retire(t);
        image=dem=table=null;width=dimension=mw=mh=0;index=null;emptyIndex=null;nextPublish=0;dirty=false;
    }
    static long xy(int x,int y){return (long)y<<32|(x&0xffffffffL);}
    TreeSet<Long> pool(int side){return free.computeIfAbsent(side,k->new TreeSet<>());}
    Slot take(int side){
        int block=side;while(block<=dimension&&pool(block).isEmpty())block*=2;
        if(block>dimension)return null;
        long key=pool(block).pollFirst();int x=(int)key,y=(int)(key>>32);
        while(block>side){block/=2;pool(block).add(xy(x+block,y));pool(block).add(xy(x,y+block));pool(block).add(xy(x+block,y+block));}
        return new Slot(x,y,side);
    }
    void release(Slot s){
        int side=s.side,x=s.x,y=s.y;pool(side).add(xy(x,y));
        while(side<dimension){
            int parent=side*2;x=x/parent*parent;y=y/parent*parent;
            TreeSet<Long> p=pool(side);long[] keys={xy(x,y),xy(x+side,y),xy(x,y+side),xy(x+side,y+side)};
            for(long k:keys)if(!p.contains(k))return;
            for(long k:keys)p.remove(k);side=parent;pool(side).add(xy(x,y));
        }
    }
    void update(TerrainPlan next){update(next,false);}
    void update(TerrainPlan next,boolean forceSquare){
        if(next==null||next.pages.isEmpty()){if(plan!=null)clear();return;}
        long area=0;for(TerrainPlan.Page p:next.pages.values())area+=(long)p.side*p.side;
        int size=512;while((long)size*size<area && size<earth.maxAtlas)size*=2;
        // Keep both axes powers of two. Each square root has its own buddy tree.
        int height=!forceSquare&&size>512&&area<=(long)size*size/2?size/2:size;
        if(area>(long)width*dimension||plan==null||plan.level!=next.level){
            clear();width=size;dimension=height;
            for(int x=0;x<width;x+=dimension)pool(dimension).add(xy(x,0));
            image=tex(width,dimension,android.opengl.GLES30.GL_SRGB8_ALPHA8);
            earth.set(prefix+"Image",image);
            if(!orbital){dem=tex(width,dimension,android.opengl.GLES30.GL_RGBA8);earth.set("dem",dem);}
        }
        boolean remap=plan==null || plan.left!=next.left || plan.top!=next.top ||
            plan.right!=next.right || plan.bottom!=next.bottom;
        if(remap){dirty=true;nextPublish=0;}
        plan=next;
        Iterator<Map.Entry<Long,Slot>> it=residents.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<Long,Slot> e=it.next();TerrainPlan.Page p=plan.pages.get(e.getKey());
            if(p==null||p.side!=e.getValue().side){release(e.getValue());it.remove();dirty=true;nextPublish=0;}
        }
        retry.keySet().retainAll(plan.pages.keySet());
        order.clear();order.addAll(plan.pages.values());order.sort(Comparator.comparingDouble(p->p.priority));cursor=0;nextScan=0;reported=false;
    }
    void pump(long now){
        if(plan==null)return;
        // Upload immediately, publish new slots together. Eviction or a remap
        // always bypasses this delay before any old slot can be drawn again.
        if(dirty&&now>=nextPublish){
            bindTable();
            nextPublish=now+(orbital?100:400);
        }
        if(reported&&residents.size()==order.size())return;
        if(now<nextScan)return;
        // Eight workers total. Bound decoded output separately from the job count.
        int limit=orbital?(earth.state.km<180?2:16):48;
        int visited=0;
        while(loading.size()<limit&&visited++<order.size()){
            if(cursor>=order.size())cursor=0;
            TerrainPlan.Page p=order.get(cursor++);long key=p.key();
            if(residents.containsKey(key)||loading.contains(key)||retry.getOrDefault(key,0L)>now)continue;
            int bytes=p.side*p.side*(orbital?4:8);
            if(inFlightBytes+bytes>8*1024*1024){cursor--;break;}
            inFlightBytes+=bytes;
            loading.add(key);int generation=epoch,level=plan.level;
            workers.execute(()->{
                if(earth.closed||generation!=epoch)return;
                TerrainPlan latest=plan;
                TerrainPlan.Page wanted=latest==null?null:latest.pages.get(key);
                if(wanted==null||wanted.side!=p.side){
                    earth.enqueue(()->{if(generation==epoch){loading.remove(key);inFlightBytes-=bytes;nextScan=0;}});
                    return;
                }
                Bitmap[] bits=null;
                int maximum=0;
                try{
                    bits=earth.images.page(p.x,p.y,level,p.side,!orbital);
                    if(!orbital)maximum=TerrainBounds.tileMaximum(bits[1]);
                }catch(Exception e){
                    if(bits!=null)for(Bitmap bitmap:bits)bitmap.recycle();
                    bits=null;
                    if(!earth.closed)Log.d("EarthTiles","Deferred "+level+"/"+p.x+"/"+p.y+": "+e);
                }
                Bitmap[] result=bits;
                int bound=maximum;
                if(earth.closed||generation!=epoch){
                    if(result!=null)for(Bitmap b:result)b.recycle();
                    return;
                }
                earth.enqueue((GodotWorld.TileUpload)()->{
                    if(generation==epoch){loading.remove(key);inFlightBytes-=bytes;}
                    TerrainPlan.Page current=plan==null?null:plan.pages.get(key);
                    if(earth.closed||epoch!=generation||current==null||current.side!=p.side){
                        if(result!=null)for(Bitmap b:result)b.recycle();return;
                    }
                    if(result==null){retry.put(key,earth.images.cacheOnly?Long.MAX_VALUE:SystemClock.elapsedRealtime()+4500);return;}
                    Slot slot=take(p.side);
                    if(slot==null){
                        // Fragmentation after a large camera move: repack once from the on-disk tile cache.
                        for(Bitmap b:result)b.recycle();TerrainPlan target=plan;clear();update(target,true);return;
                    }
                    upload(image,result[0],slot);
                    if(!orbital){
                        upload(dem,result[1],slot);
                        earth.groundBounds.addTile(p.x,p.y,level,bound);
                    }
                    residents.put(key,slot);retry.remove(key);dirty=true;
                    if(residents.size()==order.size()){nextScan=0;nextPublish=0;}
                });
            });
        }
        if(visited>=order.size())nextScan=now+350;
        if(!reported&&ready()){
            reported=true;Log.i("EarthTiles",prefix+" ready Z"+plan.level+" pages="+plan.pages.size()+" nearest="+plan.pageSide+" atlas="+width+"x"+dimension);
        }
    }
    void upload(GlImage dest,Bitmap image,Slot s){
        dest.bitmap(s.x,s.y,image);
    }
    void bindTable(){
        // Publish the height bounds before any ray can sample the new relief.
        if(!orbital)earth.groundBounds.upload(earth.textures.get("solar"));
        int w=plan.right-plan.left+1,h=plan.bottom-plan.top+1;
        if(w!=mw||h!=mh){
            GlImage old=table;table=tex(w,h,android.opengl.GLES30.GL_RGBA8);
            earth.set(prefix+"Map",table);
            if(old!=null)earth.retire(old);mw=w;mh=h;
        }
        int length=w*h*4;
        if(index==null||index.capacity()<length){
            index=GodotWorld.allocate(length);emptyIndex=new byte[length];
        }
        index.clear();index.put(emptyIndex,0,length).flip();
        for(TerrainPlan.Page p:plan.pages.values()){
            Slot s=residents.get(p.key());if(s==null)continue;
            int offset=((p.y-plan.top)*w+plan.unwrap(p.x)-plan.left)*4;
            index.put(offset,(byte)s.x);index.put(offset+1,(byte)s.y);
            index.put(offset+2,(byte)(((s.x>>8)&15)|((s.y>>8)&15)<<4));
            index.put(offset+3,(byte)(1+Integer.numberOfTrailingZeros(s.side)+16*(s.x>>12)+32*(s.y>>12)));
        }
        table.raw(0,0,h,index);
        earth.set(prefix+"Grid",(float)plan.left,(float)plan.top,(float)plan.n,(float)width);dirty=false;revision++;
    }
    boolean ready(){
        if(plan==null)return true;if(dirty)return false;
        if(residents.size()==order.size())return true;
        for(TerrainPlan.Page p:order)if(p.visible&&!residents.containsKey(p.key())){
            if(!earth.images.cacheOnly||retry.getOrDefault(p.key(),0L)!=Long.MAX_VALUE)return false;
        }
        return true;
    }
}
