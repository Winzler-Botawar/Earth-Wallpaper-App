package studio.earth.filament;

import android.service.wallpaper.WallpaperService;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.Log;
import android.view.Choreographer;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;

public final class LiveEarth extends WallpaperService {
    @Override public Engine onCreateEngine(){return new EarthEngine();}

    final class EarthEngine extends Engine implements Choreographer.FrameCallback {
        final Choreographer display=Choreographer.getInstance();
        WallpaperRenderer earth;
        boolean visible,surfaceReady;

        void scheduleFrame(){
            display.removeFrameCallback(this);
            if(visible&&surfaceReady)display.postFrameCallback(this);
        }

        @Override public void doFrame(long frameTimeNanos){
            if(!visible||!surfaceReady)return;
            earth.drawLive();
            display.postFrameCallback(this);
        }

        @Override public void onSurfaceChanged(SurfaceHolder holder,int format,int width,int height){
            surfaceReady=false;
            try{
                if(earth==null){
                    String view=Wallpapers.call(LiveEarth.this,"live",null).getString("view","{}");
                    earth=new WallpaperRenderer(LiveEarth.this,EarthState.read(view));
                }
                earth.surface(holder.getSurface(),width,height);
                requestDisplayRefresh(holder.getSurface());
                surfaceReady=true;
            }catch(Exception e){Log.e("EarthFilament","Live surface",e);}
            scheduleFrame();
        }

        private void requestDisplayRefresh(Surface surface){
            if(Build.VERSION.SDK_INT<30||!surface.isValid())return;
            DisplayManager displays=getSystemService(DisplayManager.class);
            Display.Mode mode=DisplayRefresh.fastestMode(displays.getDisplay(Display.DEFAULT_DISPLAY));
            if(mode!=null)surface.setFrameRate(mode.getRefreshRate(),Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }

        @Override public void onVisibilityChanged(boolean show){
            visible=show;
            scheduleFrame();
        }

        @Override public void onSurfaceDestroyed(SurfaceHolder holder){
            surfaceReady=false;
            display.removeFrameCallback(this);
            if(earth!=null){earth.close();earth=null;}
            super.onSurfaceDestroyed(holder);
        }
    }
}
