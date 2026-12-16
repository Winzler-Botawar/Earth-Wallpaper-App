package studio.earth.filament;

import android.app.job.*;
import android.graphics.Point;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.*;
import android.view.WindowManager;

public final class EarthSnapshotJob extends JobService {
    final Handler ui=new Handler(Looper.getMainLooper());WallpaperRenderer earth;JobParameters running;String generation;long deadline;boolean reading;
    static boolean online(android.content.Context context){
        ConnectivityManager manager=context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps=manager.getNetworkCapabilities(manager.getActiveNetwork());
        // Android's validation probe can fail while our HTTPS endpoints remain reachable.
        return caps!=null&&(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||manager.getDefaultProxy()!=null);
    }
    @Override public boolean onStartJob(JobParameters p){
        running=p;reading=false;deadline=SystemClock.elapsedRealtime()+230000;
        ui.post(()->{if(running!=p)return;try{
            generation=p.getExtras().getString("generation");Bundle args=new Bundle();args.putString("generation",generation);args.putInt("job",p.getJobId());
            Bundle snapshot=Wallpapers.call(this,"begin",args);
            String saved=snapshot.getString("view","");
            if(saved.isEmpty()){stop(false);return;}
            EarthState s=EarthState.read(saved);earth=new WallpaperRenderer(this,s);earth.refreshWeather=false;earth.enhancedStill=true;earth.frozenTime=System.currentTimeMillis()/1000.;
            Point size=new Point(snapshot.getInt("imageWidth"),snapshot.getInt("imageHeight"));
            if(size.x<=0||size.y<=0){
                // Older schedules did not save the preview size. The app uses a portrait viewport.
                getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(size);
                size.set(Math.min(size.x,size.y),Math.max(size.x,size.y));
            }
            earth.surface(null,size.x,size.y);
            earth.world.images.cacheOnly=!online(EarthSnapshotJob.this);
            if(!earth.world.images.cacheOnly&&s.weatherOn&&s.location){
                new Thread(()->{
                    try{WeatherLabel.refresh(this,s);}
                    catch(Exception e){android.util.Log.w("EarthWallpaper","Weather refresh failed",e);}
                    ui.post(()->{if(running==p)beginTicks(p);});
                },"Wallpaper weather").start();
            }
            else beginTicks(p);
        }catch(Exception e){finish(e.toString());}});return true;
    }
    // Coalesce worker completions on the same handler as EGL. The slow timer
    // still handles network retries, deadlines and the last page-table publish.
    void beginTicks(JobParameters job){
        java.util.concurrent.atomic.AtomicBoolean posted=new java.util.concurrent.atomic.AtomicBoolean();
        earth.world.uploadWake=()->{
            if(!posted.compareAndSet(false,true))return;
            ui.postDelayed(()->{
                posted.set(false);
                if(running!=job||reading)return;
                ui.removeCallbacks(tick);
                tick.run();
            },6);
        };
        tick.run();
    }
    long checkNetworkAt;
    final Runnable tick=new Runnable(){public void run(){if(running==null||reading)return;
        if(earth.failure!=null||SystemClock.elapsedRealtime()>deadline){finish("数据尚未就绪，保留上一张");return;}
        long now=SystemClock.elapsedRealtime();
        if(!earth.world.images.cacheOnly&&now>=checkNetworkAt){
            checkNetworkAt=now+1000;
            if(!online(EarthSnapshotJob.this))earth.world.images.cacheOnly=true;
        }
        JobParameters p=running;String g=generation;
        boolean offline=earth.world.images.cacheOnly;
        // draw(capture) pumps pending data and paints only once the full scene is ready.
        reading=earth.draw((bmp,err)->{
            if(bmp==null){finish(err);return;}
            long generatedAt=System.currentTimeMillis();
            String saved=earth.state.json();
            android.util.Log.i("EarthWallpaper","Rendered scheduled snapshot at "+(long)earth.frozenTime);
            new Thread(()->{String msg;try{msg=Wallpapers.publishPeriodic(EarthSnapshotJob.this,bmp,saved,g,generatedAt)?(offline?"壁纸已离线更新":"壁纸已更新"):"任务已取消";}catch(Exception e){msg=e.toString();}
                String result=msg;ui.post(()->{if(running==p)finish(result);});}).start();
        });
        if(!reading&&running==p)ui.postDelayed(this,earth.world.queue.isEmpty()?100:6);
    }};
    void finish(String text){if(running==null)return;Bundle b=new Bundle();b.putString("generation",generation);b.putString("status",text);Wallpapers.call(this,"finished",b);stop(false);}
    void stop(boolean cancelled){JobParameters p=running;running=null;ui.removeCallbacks(tick);if(earth!=null){earth.close();earth=null;}if(!cancelled&&p!=null)jobFinished(p,false);}
    public boolean onStopJob(JobParameters p){stop(true);return false;}
}
