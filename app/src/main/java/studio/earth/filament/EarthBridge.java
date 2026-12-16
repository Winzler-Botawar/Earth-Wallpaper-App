package studio.earth.filament;

import android.os.SystemClock;
import android.util.Log;
import android.opengl.GLES30;
import android.opengl.EGL14;
import android.opengl.EGLSurface;
import java.io.*;
import java.util.HashMap;
import java.util.Map;
import org.godotengine.godot.Godot;
import org.godotengine.godot.plugin.GodotPlugin;
import org.godotengine.godot.plugin.UsedByGodot;

// Called by the single-threaded Godot GLES renderer. Save bindings around streamed uploads.
public final class EarthBridge extends GodotPlugin {
    final GodotEarthActivity host;
    GodotWorld world;
    final Map<String,Object> airPose=new HashMap<>();
    AirCache airCache;
    boolean airCacheFailed,depthCacheFailed;
    volatile boolean loaded,previewAvailable;
    int misses,measured,quality;
    long previous,window,recover;
    boolean submitted; long reportAt;
    private EGLSurface previewSurface=EGL14.EGL_NO_SURFACE;
    EarthBridge(Godot engine,GodotEarthActivity host){super(engine);this.host=host;}
    @Override public String getPluginName(){return "EarthBridge";}
    @UsedByGodot public String step(int width,int height){
        EGLSurface current=EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
        if(!current.equals(previewSurface)){
            EGL14.eglSwapInterval(EGL14.eglGetCurrentDisplay(),0);
            previewSurface=current;
        }
        int[] active=new int[1],bound=new int[1],array=new int[1];
        GLES30.glGetIntegerv(GLES30.GL_ACTIVE_TEXTURE,active,0);
        GLES30.glGetIntegerv(GLES30.GL_TEXTURE_BINDING_2D,bound,0);
        GLES30.glGetIntegerv(GLES30.GL_TEXTURE_BINDING_2D_ARRAY,array,0);
        try{
            EarthState state=host.renderState;
            if(world==null)world=new GodotWorld(host.getApplicationContext(),state,true);
            world.state=state;world.width=width;world.height=height;
            for(GlImage t:world.retiring)t.close();world.retiring.clear();
            previewAvailable=world.baseReady&&world.activeMaterial==state.materialLevel;
            world.drainUploads(host.captureWanted);
            if(world.failure!=null)throw new IllegalStateException(world.failure);
            double freeze=host.freeze;boolean capture=host.captureWanted;
            loaded=world.baseReady&&(!state.clouds||world.cloudRestored);
            world.draw(freeze>0?freeze:System.currentTimeMillis()/1000.,false);
            if(world.baseReady)
                for(String name:AirCache.PARAMETERS)
                    if(world.uniforms.containsKey(name))airPose.put(name,world.uniforms.get(name));
            if(!capture)submitted=false;
            boolean take=capture&&!submitted&&world.ready()&&!world.cloudBusy;
            if(take)submitted=true;
            long now=SystemClock.elapsedRealtime();
            if(previous>0){measured++;if(now-previous>40)misses++;}
            previous=now;
            if(now-window>=1250){
                if(misses*20>=measured&&measured>2){quality=Math.min(6,quality+1);recover=now+24000;}
                else if(misses==0&&now>recover){quality=Math.max(0,quality-1);recover=now+12000;}
                measured=misses=0;window=now;
            }
            if(loaded)host.displayFrames++;
            float scale=state.automatic&&!capture?GodotWorld.SCALES[quality]:1f;
            if(host.benchmark&&now>=reportAt){
                Log.i("EarthBench",width+"x"+height+" scale="+scale+" km="+state.km+" ready="+world.ready()+" clouds="+world.cloudRestored);
                reportAt=now+5000;
            }
            if(world.weatherUpdate!=null){
                EarthState update=world.weatherUpdate;world.weatherUpdate=null;
                host.runOnUiThread(()->{if(host.state.myLat==update.myLat&&host.state.myLon==update.myLon&&host.state.weatherOn){
                    host.state.copyWeather(update);
                }});
            }
            return world.packet(scale,take,state.automatic&&!capture&&loaded&&!state.moonView&&state.clouds&&state.volume&&state.km<210?Math.max(1,(quality>=3?4:3)+state.selectedCloudQuality().divisorOffset):0,capture,host.benchmark,host.benchmarkLegacyDepth);
        }catch(Exception e){Log.e("EarthGodot","World update",e);return "{}";}
        finally{
            GLES30.glActiveTexture(active[0]);GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,bound[0]);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY,array[0]);
        }
    }
    @UsedByGodot public int[] buildTerrainDepth(int width,int height){
        if(airPose.isEmpty()||depthCacheFailed)return new int[0];
        try{
            if(airCache==null)airCache=new AirCache();
            return airCache.renderDepth(host,world,airPose,width,height);
        }catch(Exception e){
            depthCacheFailed=true;
            Log.w("EarthGodot","Shared terrain depth unavailable; using Godot depth",e);
            return new int[0];
        }
    }
    @UsedByGodot public int[] buildAirCache(int depth,int width,int height){
        if(airPose.isEmpty()||airCacheFailed)return new int[0];
        try{
            if(airCache==null)airCache=new AirCache();
            return airCache.render(host,world,airPose,depth,width,height);
        }catch(Exception e){
            airCacheFailed=true;
            Log.w("EarthGodot","Atmosphere cache unavailable; using direct shading",e);
            return new int[0];
        }
    }
    @UsedByGodot public void releaseAirCache(){
        if(airCache!=null){airCache.close();airCache=null;}
    }
    @UsedByGodot public void captureImage(byte[] jpeg){
        final double request=host.freeze;
        host.runOnUiThread(()->{
            if(!host.captureWanted||request!=host.freeze||host.isDestroyed())return;
            host.reading=true;host.captureWanted=false;
            String saved=host.state.json();
            new Thread(()->{
                String result;
                try{result=Wallpapers.publishJpeg(host,jpeg,saved,false)?host.getString(R.string.ew_set):host.getString(R.string.ew_failed);}
                catch(Exception e){result=e.toString();}
                String message=result;host.runOnUiThread(()->host.stopStill(message));
            },"Godot wallpaper capture").start();
        });
    }
    @Override public void onMainDestroy(){
        if(world!=null){world.closed=true;world.loader.shutdownNow();world.tileWorkers.shutdownNow();}
        super.onMainDestroy();
    }
}
