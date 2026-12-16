package studio.earth.filament;

import android.view.Display;

final class DisplayRefresh {
    static Display.Mode fastestMode(Display display){
        if(display==null)return null;
        Display.Mode fastest=display.getMode();
        for(Display.Mode mode:display.getSupportedModes()){
            if(mode.getPhysicalWidth()==fastest.getPhysicalWidth()
                    &&mode.getPhysicalHeight()==fastest.getPhysicalHeight()
                    &&mode.getRefreshRate()>fastest.getRefreshRate())fastest=mode;
        }
        return fastest;
    }
}
