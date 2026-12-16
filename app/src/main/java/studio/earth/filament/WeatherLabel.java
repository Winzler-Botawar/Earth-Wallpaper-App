package studio.earth.filament;

import android.content.Context;
import android.graphics.*;
import java.io.IOException;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class WeatherLabel {
    static String icon(int code){return code<=1?"☀":code<=3?"☁":code<=48?"≋":code>=95?"ϟ":(code>=71&&code<=77||code>=85&&code<=86)?"❄":"☂";}
    // The top half holds the weather row. The bottom half holds the radial marker mask.
    static final int WIDTH=216, ROW_HEIGHT=48;
    static Bitmap create(EarthState s,String place){
        Bitmap b=Bitmap.createBitmap(WIDTH*2,ROW_HEIGHT*4,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);
        c.scale(2,2);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        int center=WIDTH/2;
        p.setShader(new RadialGradient(center,ROW_HEIGHT*1.5f,ROW_HEIGHT/2f,
            new int[]{0xffffffff,0xffffffff,0xbfffffff,0x4affffff,0x12ffffff,0x00ffffff},
            new float[]{0f,.27f,.34f,.52f,.78f,1f},Shader.TileMode.CLAMP));
        c.drawCircle(center,ROW_HEIGHT*1.5f,ROW_HEIGHT/2f,p);
        p.setShader(null);
        if(s.weatherOn&&s.hasWeather()){
            p.setTypeface(Typeface.DEFAULT_BOLD);p.setTextSize(30);p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(Color.WHITE);p.setShadowLayer(3,1,2,Color.BLACK);
            c.drawText(Math.round(s.temp)+"°C",center-9,34,p);
            p.setColor(0xff49df87);p.setStrokeWidth(2);c.drawLine(center,9,center,37,p);
            p.setTextAlign(Paint.Align.LEFT);p.setColor(Color.WHITE);c.drawText(icon(s.weather),center+10,34,p);
            p.setTextAlign(Paint.Align.CENTER);p.setTextSize(12);
            String line=place.isEmpty()?(Locale.getDefault().getLanguage().equals("zh")?"当前位置":"Current location"):place;
            if(p.measureText(line)>WIDTH-12)p.setTextSize(10);
            String fitted=android.text.TextUtils.ellipsize(line,new android.text.TextPaint(p),WIDTH-12,android.text.TextUtils.TruncateAt.END).toString();
            c.drawText(fitted,center,46,p);
        }
        return b;
    }
    static void refresh(Context context,EarthState state)throws IOException,JSONException{
        WeatherService.refresh(context,state);
    }
    static void primary(Context context,EarthState state)throws IOException,JSONException{
        String url=String.format(Locale.ROOT,
                "https://earth-weather.kilokillentak.workers.dev/weather?lat=%.2f&lon=%.2f",
                state.myLat,state.myLon);
        JSONObject current=new JSONObject(new String(EarthImages.get(context,url),StandardCharsets.UTF_8));
        double temperature=current.getDouble("tempC");
        int code=current.getInt("conditionCode");
        long fetchedAt=current.getLong("fetchedAt");
        double now=System.currentTimeMillis()/1000.0;
        if(!Double.isFinite(temperature)||code<1000||fetchedAt>now+60||now-fetchedAt>=3600)
            throw new IOException("Invalid or expired current weather");
        state.weatherSource=0;
        state.temp=temperature;
        state.weather=toWmoCategory(code);
        state.weatherFetchedAt=Math.min(now,fetchedAt);
    }

    // Keep saved weather codes compatible with existing wallpaper settings.
    private static int toWmoCategory(int code){
        switch(code){
            case 1000:return 0;
            case 1003:case 1006:case 1009:return 3;
            case 1012:case 1015:case 1018:case 1021:case 1024:case 1027:case 1030:case 1033:
            case 1036:case 1039:case 1042:case 1045:case 1048:case 1135:case 1147:return 45;
            case 1087:case 1273:case 1276:case 1279:case 1282:return 95;
            case 1066:case 1069:case 1114:case 1117:case 1204:case 1207:case 1210:case 1213:
            case 1216:case 1219:case 1222:case 1225:case 1237:case 1249:case 1252:case 1255:
            case 1258:case 1261:case 1264:return 71;
            default:return 61;
        }
    }
}
