package studio.earth.filament;

import android.database.ContentObserver;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class EcoWallpaper extends WallpaperService {
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final Handler ui=new Handler(Looper.getMainLooper());
    @Override public Engine onCreateEngine(){return new StillEngine();}
    @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}

    final class StillEngine extends Engine {
        final AtomicInteger generation=new AtomicInteger();
        Bitmap image;
        String displayed="";
        boolean visible,surfaceReady,destroyed,working,redraw,visitPending;
        long retryAt;
        final Runnable check=this::checkFrame;
        final ContentObserver observer=new ContentObserver(ui){
            @Override public void onChange(boolean self){scheduleCheck();}
        };
        @Override public void onCreate(SurfaceHolder holder){
            super.onCreate(holder);
            getContentResolver().registerContentObserver(Uri.parse("content://"+getPackageName()+".wallpaper.state/eco"),false,observer);
        }
        void scheduleCheck(){
            ui.removeCallbacks(check);
            if(!destroyed&&(visitPending||(visible&&surfaceReady)))ui.post(check);
        }
        @Override public void onVisibilityChanged(boolean show){
            visible=show;redraw=true;
            // Even a brief visit triggers one due check. A committed wallpaper
            // renders to an offscreen EGL surface, independently of the launcher.
            if(!isPreview()&&show)visitPending=true;
            if(isPreview()&&!show)generation.incrementAndGet();
            scheduleCheck();
        }
        @Override public void onSurfaceChanged(SurfaceHolder h,int format,int w,int height){
            super.onSurfaceChanged(h,format,w,height);surfaceReady=true;redraw=true;scheduleCheck();
        }
        @Override public void onSurfaceRedrawNeeded(SurfaceHolder h){redraw=true;scheduleCheck();}
        @Override public void onSurfaceDestroyed(SurfaceHolder h){
            surfaceReady=false;
            if(isPreview())generation.incrementAndGet();
            scheduleCheck();
            super.onSurfaceDestroyed(h);
        }
        @Override public void onDestroy(){
            destroyed=true;generation.incrementAndGet();ui.removeCallbacks(check);
            getContentResolver().unregisterContentObserver(observer);
            if(image!=null){image.recycle();image=null;}super.onDestroy();
        }
        Bundle readFrame(){
            Bundle args=new Bundle();args.putBoolean("preview",isPreview());
            return Wallpapers.call(EcoWallpaper.this,"ecoRead",args);
        }
        void checkFrame(){
            boolean canDisplay=visible&&surfaceReady;
            if(destroyed||(!visitPending&&!canDisplay))return;
            visitPending=false;
            Bundle frame=readFrame();
            String name=frame.getString("file","");
            if(name.isEmpty()&&frame.getString("view","").isEmpty()&&!isPreview()){
                Bundle ask=new Bundle();ask.putBoolean("preview",true);
                if(!Wallpapers.call(EcoWallpaper.this,"ecoRead",ask).getString("file","").isEmpty()){
                    ui.postDelayed(check,200);return;
                }
            }
            if(canDisplay&&!name.isEmpty()&&!name.equals(displayed)){
                Bitmap loaded=BitmapFactory.decodeFile(new File(EcoFrames.directory(EcoWallpaper.this),name).getPath());
                if(loaded!=null){
                    if(image!=null)image.recycle();
                    image=loaded;displayed=name;redraw=true;
                }
            }
            if(canDisplay&&redraw&&image!=null){
                showImage(frame);
            }
            if(working || (isPreview()&&image!=null))return;
            boolean cached=canDisplay ? image!=null&&name.equals(displayed)
                    : !name.isEmpty()&&new File(EcoFrames.directory(EcoWallpaper.this),name).isFile();
            long wait=cached?millisUntilRefresh(frame):0;
            wait=Math.max(wait,retryAt-SystemClock.elapsedRealtime());
            if(wait>0){
                if(canDisplay)ui.postDelayed(check,redraw?Math.min(200,wait):wait);
                return;
            }
            working=true;
            int token=generation.get();
            android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
            int width=frame.getInt("width",0),height=frame.getInt("height",0);
            final int w=width>0?width:Math.min(dm.widthPixels,dm.heightPixels);
            final int h=height>0?height:Math.max(dm.widthPixels,dm.heightPixels);
            worker.execute(()->generate(frame,token,w,h,cached));
        }
        long millisUntilRefresh(Bundle frame){
            long age=System.currentTimeMillis()-frame.getLong("time");
            int minutes=frame.getInt(EcoFrames.INTERVAL_MINUTES,EcoFrames.DEFAULT_INTERVAL_MINUTES);
            return age>=0?minutes*60_000L-age:0;
        }
        void showImage(Bundle frame){
            SurfaceHolder holder=getSurfaceHolder();
            Canvas canvas=null;
            try{
                canvas=holder.lockCanvas();
                if(canvas==null)return;
                float scale=Math.max((float)canvas.getWidth()/image.getWidth(),(float)canvas.getHeight()/image.getHeight());
                float w=image.getWidth()*scale,h=image.getHeight()*scale;
                float x=(canvas.getWidth()-w)/2f,y=(canvas.getHeight()-h)/2f;
                canvas.drawBitmap(image,null,new RectF(x,y,x+w,y+h),new Paint(Paint.FILTER_BITMAP_FLAG));
                if(frame.getBoolean("timestamp"))Wallpapers.drawTimestamp(canvas,frame.getLong("time"));
                redraw=false;
                Log.i("EarthEco","Displayed cached frame "+frame.getLong("time"));
            }catch(RuntimeException e){Log.w("EarthEco","Surface unavailable",e);}
            finally{if(canvas!=null)holder.unlockCanvasAndPost(canvas);}
        }
        void generate(Bundle frame,int token,int w,int h,boolean cached){
            boolean failed=false;
            try{
                // Several engines can exist during a launcher transition. Re-read
                // after entering the serial worker so only one builds a due frame.
                if(token!=generation.get())return;
                Bundle latest=readFrame();
                if(!latest.getString("file","").equals(frame.getString("file","")))return;
                if(cached&&millisUntilRefresh(latest)>0)return;
                String raw=frame.getString("view","");
                EarthState state=raw.isEmpty()?EarthState.preview(EcoWallpaper.this):EarthState.read(raw);
                boolean offline=!EarthSnapshotJob.online(EcoWallpaper.this);
                if(!offline&&state.weatherOn&&state.location){
                    try{WeatherLabel.refresh(EcoWallpaper.this,state);}catch(Exception e){Log.w("EarthEco","Using cached weather",e);}
                }
                if(token!=generation.get())return;
                try(WallpaperRenderer render=new WallpaperRenderer(EcoWallpaper.this,state)){
                    render.refreshWeather=false;render.enhancedStill=true;
                    render.frozenTime=System.currentTimeMillis()/1000.;
                    render.surface(null,w,h);render.world.images.cacheOnly=offline;
                    long start=SystemClock.elapsedRealtime();
                    Log.i("EarthEco","Rendering due frame offline="+offline);
                    while(token==generation.get()){
                        long elapsed=SystemClock.elapsedRealtime()-start;
                        if(elapsed>240_000||render.failure!=null)throw new IOException("Frame data unavailable: "+render.failure);
                        if(elapsed>75_000)render.world.images.cacheOnly=true;
                        if(render.draw((bitmap,error)->{
                            try{
                                if(token!=generation.get())return;
                                Bundle next=EcoFrames.write(EcoWallpaper.this,bitmap,state.json(),System.currentTimeMillis());
                                next.putString("previous",frame.getString("file",""));
                                Wallpapers.call(EcoWallpaper.this,"ecoRefresh",next);
                            }catch(IOException e){throw new IllegalStateException(e);}
                            finally{if(bitmap!=null)bitmap.recycle();}
                        }))break;
                        Thread.sleep(80);
                    }
                }
            }catch(Exception e){failed=true;Log.w("EarthEco","Could not refresh",e);}
            finally{
                boolean retry=failed;
                ui.post(()->{working=false;if(retry)retryAt=SystemClock.elapsedRealtime()+60_000;scheduleCheck();});
            }
        }
    }
}
