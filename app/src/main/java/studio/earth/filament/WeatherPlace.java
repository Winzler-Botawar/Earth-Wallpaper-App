package studio.earth.filament;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import java.util.*;
import java.io.IOException;

final class WeatherPlace {
    static String format(Address a){
        String city=a.getLocality(), district=a.getSubLocality();
        if(city==null || city.trim().isEmpty())city=a.getAdminArea();
        if(district==null || district.trim().isEmpty())district=a.getSubAdminArea();
        if(city==null)city="";
        if(district==null || district.equals(city))return city.trim();
        return (city+" "+district).trim();
    }
    static String lookup(Context c,double lat,double lon,Locale locale,boolean offline){
        String key=locale.toLanguageTag()+":"+Math.round(lat*100)+":"+Math.round(lon*100);
        android.content.SharedPreferences cache=c.getSharedPreferences("weather_place",0);
        if(key.equals(cache.getString("key","")))return cache.getString("name","");
        if(offline)return "";
        try{
            if(!Geocoder.isPresent())return "";
            List<Address> results=new Geocoder(c,locale).getFromLocation(Math.round(lat*100)/100.,Math.round(lon*100)/100.,1);
            if(results!=null&&!results.isEmpty()){
                String name=format(results.get(0));
                if(!name.isEmpty())cache.edit().putString("key",key).putString("name",name).apply();
                return name;
            }
        }catch(IOException|RuntimeException ignored){}
        return "";
    }
}
