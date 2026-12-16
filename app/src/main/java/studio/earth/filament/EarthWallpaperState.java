package studio.earth.filament;

import android.app.WallpaperManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

public final class EarthWallpaperState extends ContentProvider {
    private static final int FIRST = 26301, SECOND = 26302;
    private static final long HALF_HOUR = 30L * 60 * 1000;
    private SharedPreferences prefs;
    private JobScheduler jobs;
    private WallpaperManager wallpapers;
    private android.content.BroadcastReceiver screenReceiver;

    private void watchScreen() {
        if (screenReceiver != null) return;
        screenReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                synchronized (EarthWallpaperState.this) {
                    if (prefs.getLong("due", Long.MAX_VALUE) <= System.currentTimeMillis()) restore(true);
                }
            }
        };
        android.content.IntentFilter events = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
        events.addAction(Intent.ACTION_USER_PRESENT);
        getContext().registerReceiver(screenReceiver, events);
    }

    @Override public boolean onCreate() {
        Context context = getContext();
        prefs = context.getSharedPreferences("wallpaper-settings", Context.MODE_PRIVATE);
        jobs = context.getSystemService(JobScheduler.class);
        wallpapers = WallpaperManager.getInstance(context);
        if (prefs.contains("generation")) watchScreen();
        return true;
    }

    private boolean schedule(String generation, int id, long delay) {
        PersistableBundle args = new PersistableBundle();
        args.putString("generation", generation);
        if (delay == 0 && android.os.Build.VERSION.SDK_INT >= 31) {
            JobInfo urgent = new JobInfo.Builder(id, new ComponentName(getContext(), EarthSnapshotJob.class))
                    .setExtras(args).setExpedited(true).build();
            if (jobs.schedule(urgent) == JobScheduler.RESULT_SUCCESS) return true;
        }
        JobInfo job = new JobInfo.Builder(id, new ComponentName(getContext(), EarthSnapshotJob.class))
                .setExtras(args).setMinimumLatency(delay).setOverrideDeadline(delay == 0 ? 0 : delay + 60000)
                .setPersisted(true).build();
        return jobs.schedule(job) == JobScheduler.RESULT_SUCCESS;
    }

    private PendingIntent wakeIntent() {
        Context context = getContext();
        Intent intent = new Intent(context, EarthRefreshReceiver.class).setAction("studio.earth.godot.REFRESH_DUE");
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private void armWake(long when) {
        getContext().getSystemService(AlarmManager.class)
                .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, wakeIntent());
    }

    private void plan(String generation, int id, long delay) {
        watchScreen();
        long due = System.currentTimeMillis() + delay;
        prefs.edit().putInt("nextJob", id).putLong("due", due).commit();
        armWake(due);
        if (!schedule(generation, id, delay)) Log.w("EarthWallpaper", "Job declined; wake alarm armed");
    }

    private boolean restore(boolean alarm) {
        if (!ownsWallpaper()) return false;
        String generation = prefs.getString("generation", "");
        int id = prefs.getInt("nextJob", FIRST);
        long now = System.currentTimeMillis();
        long due = prefs.getLong("due", 0);
        if (due == 0) { // Migrate schedules saved before the deadline was persisted.
            due = jobs.getPendingJob(id) == null ? now : now + HALF_HOUR;
            prefs.edit().putLong("due", due).commit();
        }
        // Never move an existing job later on resume. If its window was missed,
        // the independent wake alarm requests processing of the same generation.
        JobInfo existing = jobs.getPendingJob(id);
        boolean urgent = android.os.Build.VERSION.SDK_INT >= 31 && existing != null && existing.isExpedited();
        if (existing == null || (alarm && due <= now && !urgent))
            schedule(generation, id, Math.max(0L, due - now));
        armWake(due > now ? due : now + 5 * 60000L);
        return true;
    }

    private void stop() {
        if (screenReceiver != null) {
            getContext().unregisterReceiver(screenReceiver);
            screenReceiver = null;
        }
        getContext().getSystemService(AlarmManager.class).cancel(wakeIntent());
        prefs.edit().remove("generation").remove("imageWidth").remove("imageHeight").remove("snapshot").remove("owner").remove("status").remove("due").remove("updated").commit();
        jobs.cancel(FIRST);
        jobs.cancel(SECOND);
    }

    private boolean ownsWallpaper() {
        if (!prefs.contains("generation")) return false;
        if (prefs.getInt("owner", -1) == wallpapers.getWallpaperId(WallpaperManager.FLAG_SYSTEM)) return true;
        stop();
        return false;
    }

    @Override public synchronized Bundle call(String method, String unused, Bundle args) {
        Bundle result = new Bundle();
        switch (method) {
        case "ecoRead":
        case "ecoStage":
        case "ecoApply":
        case "ecoCancel":
        case "ecoPickerClosed":
        case "ecoRefresh":
            return EcoFrames.update(getContext(),prefs,method,args);
        case "saveLive":
            prefs.edit().putString("live", args.getString("view")).commit();
            break;
        case "live":
            result.putString("view", EarthState.savedView(prefs,"live"));
            break;
        case "stop":
            stop();
            break;
        case "wake":
            restore(true);
            break;
        case "timestamp":
            if(args!=null)prefs.edit().putBoolean("timestamp",args.getBoolean("enabled")).apply();
            result.putBoolean("enabled",prefs.getBoolean("timestamp",true));
            break;
        case "status":
            result.putBoolean("timestamp",prefs.getBoolean("timestamp",true));
            result.putInt(EcoFrames.INTERVAL_MINUTES,EcoFrames.intervalMinutes(prefs));
            result.putBoolean("scheduled", restore(false));
            result.putLong("due", prefs.getLong("due", 0));
            result.putLong("updated", prefs.getLong("updated", 0));
            result.putString("status", prefs.getString("status", ""));
            break;
        case "begin":
            if (ownsWallpaper() && prefs.getInt("nextJob", FIRST) == args.getInt("job") && args.getString("generation").equals(prefs.getString("generation", ""))) {
                int next = args.getInt("job") == FIRST ? SECOND : FIRST;
                plan(args.getString("generation"), next, HALF_HOUR);
                prefs.edit().putString("status", "正在生成壁纸").apply();
                result.putString("view", EarthState.savedView(prefs,"snapshot"));
                result.putInt("imageWidth",prefs.getInt("imageWidth",0));
                result.putInt("imageHeight",prefs.getInt("imageHeight",0));
            }
            break;
        case "finished":
            if (args.getString("generation").equals(prefs.getString("generation","")))
                prefs.edit().putString("status", args.getString("status")).apply();
            break;
        case "publish":
            boolean background = args.containsKey("generation");
            ParcelFileDescriptor descriptor = args.getParcelable("image");
            // The caller owns its descriptor, including on an in-process provider call.
            try (InputStream stream = new ParcelFileDescriptor.AutoCloseInputStream(
                    ParcelFileDescriptor.dup(descriptor.getFileDescriptor()))) {
                if (background && (!ownsWallpaper() ||
                    !args.getString("generation").equals(prefs.getString("generation","")))) break;
                int width=args.getInt("imageWidth"),height=args.getInt("imageHeight");
                if(width<=0||height<=0)break;
                android.graphics.Rect visible=new android.graphics.Rect(0,0,width,height);
                int id = wallpapers.setStream(stream, visible, false, WallpaperManager.FLAG_SYSTEM);
                if (id <= 0) break;
                Log.i("EarthWallpaper","Published "+width+"x"+height+" home wallpaper id="+id);
                if (background) prefs.edit().putInt("imageWidth",width).putInt("imageHeight",height).putInt("owner", id).putLong("updated", System.currentTimeMillis())
                        .putString("snapshot", args.getString("view")).commit();
                else {
                    stop();
                    if (args.getBoolean("repeat")) {
                        String generation = UUID.randomUUID().toString();
                        prefs.edit().putString("generation", generation).putInt("nextJob", FIRST).putInt("owner", id)
                            .putInt("imageWidth",width).putInt("imageHeight",height)
                            .putString("snapshot", args.getString("view")).putLong("updated", System.currentTimeMillis()).commit();
                        plan(generation, FIRST, HALF_HOUR);
                    }
                }
                result.putBoolean("ok", true);
            } catch (IOException | RuntimeException error) {
                Log.e("EarthWallpaper", "Could not replace home wallpaper", error);
            }
            break;
        default: throw new IllegalArgumentException(method);
        }
        return result;
    }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String s,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String s,String[] a) { throw new UnsupportedOperationException(); }
}
