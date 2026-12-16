package studio.earth.filament;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import java.io.*;
import org.json.*;

// One provider owns both pointers. A complete, synced JPEG is committed before
// replacing a pointer; a cancelled system preview cannot replace the active view.
final class EcoFrames {
    static final String ACTIVE="ecoActive", PENDING="ecoPending";
    static final String INTERVAL_MINUTES="ecoIntervalMinutes";
    static final int DEFAULT_INTERVAL_MINUTES=30;
    static int intervalMinutes(SharedPreferences prefs){
        return prefs.getInt(INTERVAL_MINUTES,DEFAULT_INTERVAL_MINUTES);
    }
    private static void notifyChanged(Context c){
        c.getContentResolver().notifyChange(android.net.Uri.parse("content://"+c.getPackageName()+".wallpaper.state/eco"),null);
    }
    static boolean selected(Context c){
        android.app.WallpaperInfo info=android.app.WallpaperManager.getInstance(c).getWallpaperInfo();
        return info!=null&&new android.content.ComponentName(c,EcoWallpaper.class).equals(info.getComponent());
    }
    static File directory(Context c){return c.getDir("eco-frames",Context.MODE_PRIVATE);}
    static Bundle write(Context c,Bitmap image,String view,long time)throws IOException{
        File file=File.createTempFile("earth-", ".jpg",directory(c));
        boolean complete=false;
        try(FileOutputStream out=new FileOutputStream(file)){
            if(!image.compress(Bitmap.CompressFormat.JPEG,96,out))throw new IOException("JPEG encoding failed");
            out.getFD().sync();complete=true;
        }finally{if(!complete)file.delete();}
        Bundle frame=new Bundle();
        frame.putString("file",file.getName());frame.putString("view",view);frame.putLong("time",time);
        frame.putInt("width",image.getWidth());frame.putInt("height",image.getHeight());return frame;
    }
    static Bundle read(SharedPreferences prefs,String key)throws JSONException{
        Bundle b=new Bundle();JSONObject j=new JSONObject(prefs.getString(key,"{}"));
        b.putString("file",j.optString("file"));b.putString("view",j.optString("view"));
        b.putLong("time",j.optLong("time"));b.putInt("width",j.optInt("width"));b.putInt("height",j.optInt("height"));
        if(j.has(INTERVAL_MINUTES))b.putInt(INTERVAL_MINUTES,j.getInt(INTERVAL_MINUTES));
        return b;
    }
    static String encode(Bundle b)throws JSONException{
        JSONObject j=new JSONObject();
        for(String k:new String[]{"file","view","time","width","height"})j.put(k,b.get(k));
        if(b.containsKey(INTERVAL_MINUTES))j.put(INTERVAL_MINUTES,b.getInt(INTERVAL_MINUTES));
        return j.toString();
    }
    static boolean accepted(Context c,SharedPreferences prefs){
        int before=prefs.getInt("ecoBeforeId",-1);
        int now=android.app.WallpaperManager.getInstance(c).getWallpaperId(android.app.WallpaperManager.FLAG_SYSTEM);
        return before>=0 && before!=now && selected(c);
    }
    static Bundle update(Context c,SharedPreferences prefs,String op,Bundle args){
        try{
            Bundle active=read(prefs,ACTIVE),pending=read(prefs,PENDING);
            String old=active.getString("file"),stage=pending.getString("file");
            if(op.equals("ecoRead")){
                // Some system pickers bind the actual engine before (or without)
                // returning RESULT_OK. The applied component and changed home ID
                // also establish that the pending selection was accepted.
                if(!args.getBoolean("preview")&&!stage.isEmpty()&&accepted(c,prefs)){
                    Bundle applied=new Bundle();applied.putString("seed",stage);
                    update(c,prefs,"ecoApply",applied);
                    active=pending;
                }
                Bundle chosen=args.getBoolean("preview")&&!stage.isEmpty()?pending:active;
                chosen.putBoolean("timestamp",prefs.getBoolean("timestamp",true));
                if(!chosen.containsKey(INTERVAL_MINUTES))chosen.putInt(INTERVAL_MINUTES,intervalMinutes(prefs));
                return chosen;
            }
            SharedPreferences.Editor edit=prefs.edit();
            String obsolete="";
            if(op.equals("ecoStage")){
                edit.putString(PENDING,encode(args));
                edit.putInt("ecoBeforeId",android.app.WallpaperManager.getInstance(c).getWallpaperId(android.app.WallpaperManager.FLAG_SYSTEM));
                obsolete=stage;
            }else if(op.equals("ecoRefresh")){
                if(!old.equals(args.getString("previous"))){
                    new File(directory(c),args.getString("file")).delete();return Bundle.EMPTY;
                }
                edit.putString(ACTIVE,encode(args));obsolete=old;
            }else{
                if(stage.isEmpty()||!stage.equals(args.getString("seed")))return Bundle.EMPTY;
                edit.remove(PENDING).remove("ecoBeforeId");
                if(op.equals("ecoApply") || (op.equals("ecoPickerClosed") && accepted(c,prefs))){
                    int minutes=pending.getInt(INTERVAL_MINUTES,intervalMinutes(prefs));
                    pending.remove(INTERVAL_MINUTES);
                    edit.putString(ACTIVE,encode(pending)).putInt(INTERVAL_MINUTES,minutes);
                    obsolete=old;
                }
                else obsolete=stage;
            }
            if(!edit.commit())throw new IllegalStateException("Could not save wallpaper state");
            if(!obsolete.isEmpty())new File(directory(c),obsolete).delete();
            notifyChanged(c);
            return Bundle.EMPTY;
        }catch(JSONException e){throw new IllegalStateException(e);}
    }
}
