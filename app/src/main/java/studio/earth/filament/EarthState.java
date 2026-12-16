package studio.earth.filament;

import org.json.*;
import android.content.Context;
import android.content.SharedPreferences;

final class EarthState implements Cloneable {
    double lon=-16,lat=22,km=12400,yaw,pitch,roll, anchor=System.currentTimeMillis()/1000.0;
    double myLat,myLon,temp,weatherFetchedAt,clockOffset; int clockVersion=1; boolean automatic=true,locked=false,night=false,peak=false; int weather=-1,weatherSource=0;
    boolean clouds=true,volume=true,shadows=true,follow=false,fast=false,location=false,weatherOn=false,fps=true;
    boolean moonView=false;
    enum CloudQuality {
        LOW(0.625f, 1),
        STANDARD(1f, 0),
        HIGH(1.5f, -1),
        ULTRA(2f, -2);

        
        final float budget;
        final int divisorOffset;
        CloudQuality(float budget,int divisorOffset){
            this.budget=budget;this.divisorOffset=divisorOffset;
        }
    }
    static final CloudQuality[] CLOUD_LEVELS=CloudQuality.values();
    int cloudQuality=CloudQuality.STANDARD.ordinal();
    CloudQuality selectedCloudQuality(){
        return cloudQuality>=0&&cloudQuality<CLOUD_LEVELS.length?CLOUD_LEVELS[cloudQuality]:CloudQuality.STANDARD;
    }
    
    
    int materialLevel=0;
    static final double ORBIT_HEIGHT=23500;
    static final double MOON_RADIUS=1737.4, MOON_ORBIT_HEIGHT=9000;
    // Approximate the regional field of view of the reference wallpaper at maximum zoom.
    static final double LOW_MIN_KM=4500;
    void setAltitude(double value){km=clamp(value,!moonView&&materialLevel==2?LOW_MIN_KM:0,43000);}
    void setMaterialLevel(int value){
        materialLevel=value>=0&&value<3?value:0;
        setAltitude(km);
    }
    
    int waterQuality=1;
    boolean waterEffects=true;
    
    int caustics=1;
    int causticLevel(){return caustics>=0&&caustics<3?caustics:1;}
    int waterLevel(){return waterQuality>=0&&waterQuality<3?waterQuality:1;}
    // Height zero is standing eye level. The offset lets a multiplicative gesture
    // reach zero and zoom out again without a separate ground mode.
    static final double EYE_HEIGHT=.0017, ZOOM_OFFSET=.008;
    void zoom(double factor){setAltitude((km+ZOOM_OFFSET)*factor-ZOOM_OFFSET);}
    static final double RAD=Math.PI/180, R=6371;
    EarthState(){ resetOrbit(); }
    void resetOrbit(){
        moonView=false;
        double now=System.currentTimeMillis()/1000.;
        followAt(follow,now);
        night=peak=false;double[] sunlight=sun(now);
        lon=Math.IEEEremainder(Math.atan2(-sunlight[0],sunlight[2])/RAD+38,360);
        anchor=now;lat=18;km=ORBIT_HEIGHT;yaw=pitch=roll=0;
    }
    double sidereal(double now){
        double days=simulationTime(now)/86400.-10957.5;
        return Math.IEEEremainder(280.46061837+360.98564736629*days,360)/360.;
    }
    static double clamp(double v,double a,double b){return Math.max(a,Math.min(b,v));}
    // East-positive Earth-fixed longitude of a camera stationary in inertial space.
    static final double SIDEREAL_DEGREES_PER_SECOND=360.98564736629/86400.;
    static final double LUNAR_DEGREES_PER_SECOND=360./(27.321661*86400.);
    double simulationTime(double now){return fast?now+clockOffset+(now-anchor)*119:now;}
    double longitude(double now){
        return Math.IEEEremainder(lon-(follow?0:(now-anchor)*(fast?120:1)*(moonView?LUNAR_DEGREES_PER_SECOND:SIDEREAL_DEGREES_PER_SECOND)),360);
    }
    void followAt(boolean next,double now){
        lon=longitude(now);
        clockOffset=simulationTime(now)-now;
        anchor=now;
        follow=next;
    }
    void follow(boolean next){followAt(next,System.currentTimeMillis()/1000.);}
    void setFast(boolean next,double now){
        followAt(follow,now);
        fast=next;
        clockOffset=0;
    }
    void aimLongitude(double target,double now){
        lon+=Math.IEEEremainder(target-longitude(now),360);
    }
    // Principal Meeus lunar terms, referred to the mean equinox of date.
    double[] moon(double now){
        double days=simulationTime(now)/86400.-10957.5;
        double l=RAD*(218.316448+13.17639648*days);
        double d=RAD*(297.850192+12.19074912*days);
        double m=RAD*(357.529109+0.98560028*days);
        double a=RAD*(134.963396+13.06499295*days);
        double f=RAD*(93.272095+13.22935024*days);
        double longitude=l + RAD*(6.289*Math.sin(a) + 1.274*Math.sin(2*d-a) + .658*Math.sin(2*d) + .214*Math.sin(2*a) - .186*Math.sin(m) - .114*Math.sin(2*f) + .059*Math.sin(2*d-2*a) + .057*Math.sin(2*d-m-a) + .053*Math.sin(2*d+a) + .046*Math.sin(2*d-m));
        double latitude=RAD*(5.128*Math.sin(f) + .280*Math.sin(a+f) + .277*Math.sin(a-f) + .173*Math.sin(2*d-f) + .055*Math.sin(2*d-a+f) + .046*Math.sin(2*d-a-f) + .033*Math.sin(2*d+f) + .017*Math.sin(2*a+f));
        double distance=385000.56 - 20905*Math.cos(a) - 3699*Math.cos(2*d-a) - 2956*Math.cos(2*d) - 570*Math.cos(2*a) + 246*Math.cos(2*a-2*d) - 205*Math.cos(m-2*d) - 171*Math.cos(a+2*d) - 152*Math.cos(a+m-2*d);
        double obliquity=RAD*(23.4393 - .0000003563*days);
        double x=Math.cos(latitude)*Math.cos(longitude);
        double y=Math.cos(latitude)*Math.sin(longitude)*Math.cos(obliquity)-Math.sin(latitude)*Math.sin(obliquity);
        double z=Math.cos(latitude)*Math.sin(longitude)*Math.sin(obliquity)+Math.sin(latitude)*Math.cos(obliquity);
        double hour=Math.atan2(y,x)-RAD*(280.46061837+360.98564736629*days);
        double equator=Math.hypot(x,y)*distance;
        return new double[]{-equator*Math.sin(hour),z*distance,equator*Math.cos(hour)};
    }
    void viewMoon(double now){
        moonView=true;
        night=peak=false;
        // Start above the illuminated hemisphere with the terminator in view.
        double[][] frame=referenceFrame(now);
        double[] sunlight=sun(now);
        lon=Math.atan2(-dot(sunlight,frame[0]),dot(sunlight,frame[2]))/RAD+25;
        lat=Math.asin(clamp(dot(sunlight,frame[1]),-1,1))/RAD;
        anchor=now;km=MOON_ORBIT_HEIGHT;yaw=pitch=roll=0;
    }
    double radius(){return moonView?MOON_RADIUS:R;}
    double[] centre(double now){return moonView?moon(now):new double[3];}
    double[][] referenceFrame(double now){
        if(!moonView)return new double[][]{{1,0,0},{0,1,0},{0,0,1}};
        double[] moonPosition=moon(now);
        double[] front=sum(moonPosition,-1/Math.sqrt(dot(moonPosition,moonPosition)),moonPosition,0);
        double hour=(-.25-sidereal(now))*2*Math.PI;
        double[] pole={-.398*Math.sin(hour),.917,.398*Math.cos(hour)};
        double[] east=cross(front,pole);
        east=sum(east,1/Math.sqrt(dot(east,east)),east,0);
        return new double[][]{sum(east,-1,east,0),cross(east,front),front};
    }
    static double[] inFrame(double[] v,double[][] frame){
        return sum(sum(frame[0],v[0],frame[1],v[1]),1,frame[2],v[2]);
    }
    double[] sun(double now){
        double days=simulationTime(now)/86400.-10957.5;
        double an=(357.529+.98560028*days)*RAD;
        double l=(280.459+.98564736*days+1.915*Math.sin(an)+.020*Math.sin(2*an))*RAD;
        double e=(23.4393-3.563e-7*days)*RAD;
        double ra=Math.atan2(Math.cos(e)*Math.sin(l),Math.cos(l))/RAD;
        return dir(ra-280.46061837-360.98564736629*days,Math.asin(Math.sin(e)*Math.sin(l))/RAD);
    }
    static double[] dir(double lon,double lat){double a=lon*RAD,b=lat*RAD;return new double[]{-Math.cos(b)*Math.sin(a),Math.sin(b),Math.cos(b)*Math.cos(a)};}
    static double[] sum(double[] a,double x,double[] b,double y){return new double[]{a[0]*x+b[0]*y,a[1]*x+b[1]*y,a[2]*x+b[2]*y};}
    static double dot(double[] a,double[] b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
    static double[] cross(double[] a,double[] b){return new double[]{a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};}
    double[][] basis(double now){
        double[][] frame=referenceFrame(now);
        double lng=longitude(now);
        double[] n=inFrame(dir(lng,lat),frame),east=inFrame(dir(lng+90,0),frame),north=cross(east,n);
        double[] right=sum(east,-Math.cos(yaw),n,Math.sin(yaw));
        double[] horizontal=sum(n,-Math.cos(yaw),east,-Math.sin(yaw));
        double[] f=sum(horizontal,Math.cos(pitch),north,Math.sin(pitch));
        double[] u=cross(right,f);
        double[] rotated=sum(right,Math.cos(roll),u,Math.sin(roll));
        double[] position=sum(centre(now),1,n,radius()+km+(moonView?EYE_HEIGHT:0));
        return new double[][]{position,f,sum(rotated,-1,n,0),cross(rotated,f)};
    }
    static double[] rotate(double[] v,double[] axis,double radians){
        double c=Math.cos(radians),s=Math.sin(radians);
        return sum(sum(v,c,cross(axis,v),s),1,axis,(1-c)*dot(axis,v));
    }
    void pose(double[] pos,double[] forward,double[] screenRight,double now){
        double[] offset=sum(pos,1,centre(now),-1);
        double len=Math.sqrt(dot(offset,offset));
        if(len<1e-9)return;
        setAltitude(len-radius()-(moonView?EYE_HEIGHT:0));
        double[][] frame=referenceFrame(now);
        aimLongitude(Math.atan2(-dot(offset,frame[0]),dot(offset,frame[2]))/RAD,now);
        lat=Math.asin(clamp(dot(offset,frame[1])/len,-1,1))/RAD;
        double[] n=inFrame(dir(longitude(now),lat),frame),e=inFrame(dir(longitude(now)+90,0),frame),north=cross(e,n);
        pitch=Math.asin(clamp(dot(forward,north),-1,1));yaw=Math.atan2(-dot(forward,e),-dot(forward,n));
        double[] right=sum(e,-Math.cos(yaw),n,Math.sin(yaw));
        roll=Math.atan2(-dot(screenRight,cross(right,forward)),-dot(screenRight,right));
    }
    void turn(double dx,double dy,boolean orbit){
        double now=System.currentTimeMillis()/1000.;double[][] b=basis(now);
        double sensitivity=orbit?.13*clamp((km+EYE_HEIGHT)/radius(),0,1)*RAD:1;
        double[] axis=sum(b[3],dx,b[2],dy);double len=Math.sqrt(dot(axis,axis));if(len<1e-9)return;
        axis=sum(axis,1/len,axis,0);double radians=len*sensitivity;
        double[] origin=centre(now);
        double[] position=orbit?sum(origin,1,rotate(sum(b[0],1,origin,-1),axis,radians),1):b[0];
        pose(position,rotate(b[1],axis,radians),rotate(b[2],axis,radians),now);
    }
    void pan(double dx,double dy,double height){
        double now=System.currentTimeMillis()/1000.;double[][] b=basis(now);
        double scale=2*(km+EYE_HEIGHT)*TerrainPlan.TAN/Math.max(1,height);
        double[] p=sum(sum(b[0],1,b[2],-dx*scale),1,b[3],dy*scale);pose(p,b[1],b[2],now);
    }
    boolean hasWeather(){
        double age=System.currentTimeMillis()/1000.0-weatherFetchedAt;
        return weather>=0&&age>=0&&age<21600;
    }
    boolean weatherStale(){return System.currentTimeMillis()/1000.0-weatherFetchedAt>=3600;}
    void copyWeather(EarthState source){
        weatherSource=source.weatherSource;
        weather=source.weather;
        temp=source.temp;
        weatherFetchedAt=source.weatherFetchedAt;
    }
    // Only primitive instance fields. Keep the storage migration rules out of the UI frame loop.
    EarthState renderCopy(){
        try{
            EarthState s=(EarthState)super.clone();
            if(!s.hasWeather()){s.weather=-1;s.temp=0;s.weatherFetchedAt=0;}
            // Match the previous preview snapshot. Saving/loading still uses read/json.
            if(s.fast)s.setFast(false,System.currentTimeMillis()/1000.);
            s.setMaterialLevel(s.materialLevel);
            return s;
        }catch(CloneNotSupportedException impossible){throw new AssertionError(impossible);}
    }
    String json(){try {JSONObject j=new JSONObject();
        for(java.lang.reflect.Field f:EarthState.class.getDeclaredFields()) if(!java.lang.reflect.Modifier.isStatic(f.getModifiers()))j.put(f.getName(),f.get(this));
        if(!hasWeather()){
            j.remove("weather");j.remove("temp");j.remove("weatherFetchedAt");
        }
        return j.toString();
    }catch(Exception e){throw new IllegalStateException(e);}}
    static EarthState read(String raw){EarthState s=new EarthState();try{JSONObject j=new JSONObject(raw);
        for(java.lang.reflect.Field f:EarthState.class.getDeclaredFields()) if(!java.lang.reflect.Modifier.isStatic(f.getModifiers())&&j.has(f.getName())){
            if(f.getType()==double.class)f.setDouble(s,j.getDouble(f.getName())); else if(f.getType()==boolean.class)f.setBoolean(s,j.getBoolean(f.getName())); else if(f.getType()==int.class)f.setInt(s,j.getInt(f.getName()));
        }
        // Legacy presets silently enabled follow with an unlocked camera. The
        // explicit Earth lock always saved locked=true. Preserve its ground point.
        if(!j.has("clockVersion")){
            if(s.follow&&!s.locked)s.followAt(false,System.currentTimeMillis()/1000.);
            if(!s.fast)s.clockOffset=0;
        }
    }catch(Exception ignored){}
        if(s.fast)s.setFast(false,System.currentTimeMillis()/1000.);
        s.setMaterialLevel(s.materialLevel);return s;
    }
    static String savedView(SharedPreferences prefs,String key){
        String raw=prefs.getString(key,"");
        if(!raw.isEmpty()&&!raw.contains("\"clockVersion\"")){
            raw=read(raw).json();
            prefs.edit().putString(key,raw).commit();
        }
        return raw;
    }
    static EarthState preview(Context c){return read(savedView(c.getSharedPreferences("preview",0),"view"));}
    void save(Context c){c.getSharedPreferences("preview",0).edit().putString("view",json()).apply();}
}
