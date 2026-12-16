package studio.earth.filament;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class EarthRefreshReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        boolean due = "studio.earth.godot.REFRESH_DUE".equals(intent.getAction());
        Wallpapers.call(context, due ? "wake" : "status", null);
    }
}
