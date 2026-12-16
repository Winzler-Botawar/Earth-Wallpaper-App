package studio.earth.filament;

import android.content.Context;
import android.util.Log;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import org.json.*;

/** Shared by preview, live wallpaper and scheduled snapshots. */
final class WeatherService {
    private static long retryPrimaryAfter;
    static synchronized void refresh(Context context,EarthState state)throws IOException,JSONException{
        long now=System.currentTimeMillis();
        if(now>=retryPrimaryAfter){
            try{WeatherLabel.primary(context,state);retryPrimaryAfter=0;return;}
            catch(IOException|JSONException failure){
                retryPrimaryAfter=now+5*60*1000;
                Log.w("EarthWeather","Primary failed; trying MET Norway",failure);
            }
        }
        String url=String.format(Locale.ROOT,
            "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.2f&lon=%.2f",state.myLat,state.myLon);
        HttpURLConnection connection=EarthNetwork.open(context,url);
        connection.setConnectTimeout(5500);connection.setReadTimeout(12000);
        connection.setRequestProperty("User-Agent","EarthWallpaper/0.49.2 studio.earth.godot https://earth-weather.kilokillentak.workers.dev/weather");
        try{
            JSONObject body=new JSONObject(new String(EarthImages.bytes(connection.getInputStream()),StandardCharsets.UTF_8));
            applyForecast(body,state,System.currentTimeMillis()/1000);
        }finally{connection.disconnect();}
    }
    static void applyForecast(JSONObject body,EarthState state,long now)throws IOException,JSONException{
        JSONObject props=body.getJSONObject("properties");
        long updated=Instant.parse(props.getJSONObject("meta").getString("updated_at")).getEpochSecond();
        if(updated>now+300||now-updated>21600)throw new IOException("Expired forecast");
        JSONArray series=props.getJSONArray("timeseries");
        JSONObject chosen=null;long closest=Long.MAX_VALUE,validAt=0;
        for(int i=0;i<series.length();i++){
            JSONObject item=series.getJSONObject(i);
            long t=Instant.parse(item.getString("time")).getEpochSecond();
            long distance=Math.abs(t-now);
            if(distance<closest){closest=distance;chosen=item;validAt=t;}
        }
        if(chosen==null||closest>3600)throw new IOException("No near-current forecast");
        JSONObject data=chosen.getJSONObject("data");
        double temp=data.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature");
        JSONObject summary=data.optJSONObject("next_1_hours");
        if(summary==null)summary=data.optJSONObject("next_6_hours");
        if(summary==null)throw new IOException("Missing forecast condition");
        String symbol=summary.getJSONObject("summary").getString("symbol_code");
        int code=category(symbol);
        if(!Double.isFinite(temp)||temp < -100||temp>70||code<0)throw new IOException("Invalid forecast");
        state.temp=temp;state.weather=code;state.weatherSource=1;
        // Timestamp reflects forecast validity, never the time a stale response was downloaded.
        state.weatherFetchedAt=Math.min(now,Math.min(validAt,updated));
    }
    static int category(String symbol){
        if(symbol.contains("thunder"))return 95;
        if(symbol.contains("snow")||symbol.contains("sleet"))return 71;
        if(symbol.contains("rain"))return 61;
        if(symbol.startsWith("fog"))return 45;
        if(symbol.startsWith("clearsky"))return 0;
        if(symbol.startsWith("fair"))return 1;
        if(symbol.startsWith("partlycloudy"))return 2;
        if(symbol.startsWith("cloudy"))return 3;
        return -1;
    }
}
