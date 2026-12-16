uniform sampler2D t_cloudLayer : filter_nearest, repeat_disable;
uniform bool u_separate;
uniform bool u_writeStatic;
uniform bool u_readStatic;
uniform sampler2D t_static : filter_nearest, repeat_disable;
uniform bool u_cachedDepth;
uniform bool u_cachedAir;
uniform highp sampler2DArray t_air : filter_nearest, repeat_disable;

vec3 applyCachedAir(vec3 background,vec2 uv,vec3 eye,vec3 ray,float terrain,vec3 sun){
    ivec2 size=textureSize(t_air,0).xy;
    vec2 pos=uv*vec2(size)-0.5;
    ivec2 base=ivec2(floor(pos));
    vec2 f=fract(pos);
    bool sky=terrain>=1e7;
    float depth=sky?-1.0:log2(1.0+terrain);
    vec3 color=vec3(0.0);
    float total=0.0;
    for(int y=0;y<2;y++)for(int x=0;x<2;x++){
        ivec2 pixel=clamp(base+ivec2(x,y),ivec2(0),size-1);
        vec4 transmission=texelFetch(t_air,ivec3(pixel,0),0);
        if((transmission.a<0.0)!=sky)continue;
        float weight=(x==0?1.0-f.x:f.x)*(y==0?1.0-f.y:f.y);
        weight*=1.0-smoothstep(0.025,0.12,abs(depth-transmission.a));
        if(weight<=0.0)continue;
        vec3 radiance=texelFetch(t_air,ivec3(pixel,1),0).rgb;
        color+=weight*(background*transmission.rgb+radiance);
        total+=weight;
    }
    // A one-pixel ridge can be absent from every half-resolution ray.
    if(total<0.01)return ThroughAir(background,eye,ray,terrain,sun);
    return color/total;
}

 vec4 reconstructCloud(vec2 uv,float terrain,vec2 pixel,vec3 eye,vec3 ray,float volumeWeight){
    ivec2 size=textureSize(t_cloudLayer,0);
    vec2 pos=uv*vec2(size)-0.5;
    ivec2 center=ivec2(floor(pos+0.5));
    float grazing=1.0-smoothstep(0.06,0.22,abs(dot(normalize(eye),ray)));
    float low=1.0-smoothstep(13.0,25.0,length(eye)-R);
    float radius=1.0+0.5*grazing*low;
    bool sky=terrain>=1e7;
    float target=log2(1.0+terrain);
    vec4 sum=vec4(0);
    float total=0.0;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        ivec2 tap=center+ivec2(x,y);
        vec2 tent=max(vec2(0.0),radius-abs(pos-vec2(tap)));
        float weight=tent.x*tent.y;
        if(weight<=0.0)continue;
        tap=clamp(tap,ivec2(0),size-1);
        float z=cachedDistance((vec2(tap)+0.5)/vec2(size));
        if((z>=1e7)!=sky)continue;
        if(!sky){
            float delta=log2(1.0+z)-target;
            // Samples clipped by farther terrain may include occluded clouds.
            weight*=1.0-smoothstep(0.012,delta>0.0?0.035:0.075,abs(delta));
        }
        if(weight<=0.0)continue;
        vec4 cloud=texelFetch(t_cloudLayer,tap,0);
        sum+=weight*cloud;total+=weight;
    }
    if(total>0.0001)return sum/total;
    // A thin ridge can cover none of the neighboring low-resolution rays.
    vec4 sampleCloud=volume(eye,ray,u_sun,terrain,volumeWeight,pixel);
    return vec4(sampleCloud.rgb*sampleCloud.a,sampleCloud.a);
 }

uniform vec3 u_moon;

// The final sky-array slice holds the LRO equirectangular map (0° at centre).
vec3 paintMoon(vec3 skyColor,vec3 relativeEye,vec3 ray,vec3 sun,float pixelAngle){
    const float radius=1737.4;
    vec3 centre=-relativeEye;
    float along=dot(centre,ray);
    if(along<=0.0)return skyColor;
    vec3 offset=ray*along-centre;
    float edge=max(0.1,0.5*along*pixelAngle);
    if(dot(offset,offset)>(radius+edge)*(radius+edge))return skyColor;
    float b=length(offset);
    vec3 n=normalize(offset-ray*sqrt(max(0.0,radius*radius-b*b)));
    vec3 front=-normalize(u_moon);
    // Approximate synchronous rotation. The lunar north pole is near the
    // ecliptic pole (RA 270 degrees, declination 66.56 degrees).
    float hour=(-0.25-u_sidereal)*2.0*earthPi;
    vec3 pole=vec3(-0.398*sin(hour),0.917,0.398*cos(hour));
    vec3 east=normalize(cross(front,pole));
    vec3 north=cross(east,front);
    vec2 uv=globeUV(vec3(-dot(n,east),dot(n,north),dot(n,front)));
    float lod=max(0.0,log2(float(textureSize(t_stars,0).x)*pixelAngle*along/(earthPi*radius)));
    vec3 surface=textureLod(t_stars,vec3(uv,32.0),lod).rgb;
    float daylight=max(0.0,dot(n,sun));
    vec3 color=surface*(0.014+1.8*daylight);
    return mix(skyColor,color,1.0-smoothstep(radius-edge,radius+edge,b));
}

void fragment(){
 vec2 screen_xy=vec2(UV.x*2.0-1.0,1.0-UV.y*2.0);

   vec4 previous=vec4(0.0);
   if(u_readStatic)previous=textureLod(t_static,UV,0.0);
   if(previous.a>0.99){
       COLOR=vec4(previous.rgb,1.0);
   }else{
   bool animatedWater=false;
   vec4 camera=cameraPose();
   vec3 eye=camera.xyz,sun=u_sun;
   vec3 ray=normalize(u_fwd+screen_xy.x*u_right+screen_xy.y*u_up);
   float pixelAngle=max(length(dFdx(ray)),length(dFdy(ray)));
   float altitude=length(eye)-R;
   vec2 shell=hit(eye,ray,R+9.0), air=hit(eye,ray,R+100.0);
   float terrain=u_cachedDepth?cachedDistance(UV):terrainDistance(eye,ray,shell,camera.w);
   // Keep lunar intersections near the origin even when the observer is metres
   // above the Moon. Earth-fixed coordinates otherwise lose centimetres.
   vec2 lunar=hit(u_moonEye,ray,1737.4);
   bool moonForeground=lunar.x>0.0 && lunar.x<terrain;
   bool earthSurface=terrain<1e7 && !moonForeground;
   vec3 col;
   if(!earthSurface){
   float angle=length(ray-sun);
   vec2 fixedSky=globeUV(ray); float ra=(fixedSky.x-0.5+u_sidereal)*2.0*earthPi;
   vec3 inertial=vec3(-sin(ra)*sqrt(max(0.0,1.0-ray.y*ray.y)),ray.y,cos(ra)*sqrt(max(0.0,1.0-ray.y*ray.y)));
   vec3 galaxy=vec3(inertial.x,0.8660254*inertial.y-0.5*inertial.z,0.5*inertial.y+0.8660254*inertial.z);
   vec2 sky=vec2(fract(0.5+atan(galaxy.x,galaxy.z)/(2.0*earthPi)),clamp(0.5-asin(clamp(galaxy.y,-1.0,1.0))/earthPi,0.0,0.999999));
   vec2 grid=sky*vec2(8,4),dx=dFdx(sky),dy=dFdy(sky);
   dx.x-=round(dx.x);dy.x-=round(dy.x);
   vec3 stars=textureGrad(t_stars,vec3(fract(grid),floor(grid.x)+8.0*floor(grid.y)),dx*vec2(8,4),dy*vec2(8,4)).rgb;
   float tangent=dot(ray,normalize(eye)), horizontal=abs(dot(ray-sun,normalize(eye)));
   float low=exp(-abs(tangent)*8.0)*exp(-max(0.0,altitude)/38.0);
   float glow=1.8*exp(-angle/0.024)+0.42*exp(-angle/0.105)+0.32*exp(-angle/0.16-horizontal/0.0035);
   float core=1.0-smoothstep(0.004,0.008,angle);
   col=vec3(0.00035,0.0005,0.001)+0.85*stars+mix(vec3(0.27,0.54,1),vec3(1,0.28,0.038),low)*glow+vec3(5,4.7,4.3)*core;
   if(lunar.y>0.0 && !earthSurface)col=paintMoon(col,u_moonEye,ray,sun,pixelAngle);
   }
   if(earthSurface){
     vec3 p=eye+ray*terrain,n=normalize(p);
     vec2 uv=globeUV(n);
     vec2 quadrant=vec2(fract(uv.x),clamp(uv.y,0.0,0.9999999))*2.0;
     vec2 dayDx=dFdx(uv),dayDy=dFdy(uv);dayDx.x-=round(dayDx.x);dayDy.x-=round(dayDy.x);
     vec3 albedo=textureGrad(t_day,vec3(fract(quadrant),floor(quadrant.x)+2.0*floor(quadrant.y)),dayDx*2.0,dayDy*2.0).rgb;
     vec3 ids=textureGrad(t_lights,geoUV(uv),dayDx*vec2(2,1),dayDy*vec2(2,1)).rgb;
#ifndef ORBIT_VIEW
     vec4 win=u_marble;
     vec2 local=vec2(fract(uv.x-win.x/40.0)*40.0,uv.y*20.0-win.y)*0.5;
     if(win.z>0.0 && inside(local)){
       vec2 cell=local*2.0;vec2 dx=dFdx(uv),dy=dFdy(uv);dx.x-=round(dx.x);dy.x-=round(dy.x);
       vec4 marbleData=textureGrad(t_marbleDay,vec3(fract(cell),floor(cell.x)+2.0*floor(cell.y)),dx*vec2(40,20),dy*vec2(40,20));
       albedo=mix(albedo,marbleData.rgb,win.z); ids.r=mix(ids.r,marbleData.a,win.z);
     }
     vec3 orbit=address(uv,u_orbitGrid,t_orbitMap,textureSize(t_orbitImage,0));
     if(orbit.z>0.0){
       vec4 sat=textureLod(t_orbitImage,orbit.xy,0.0);
       float blend=(1.0-smoothstep(850.0,1150.0,altitude))*smoothstep(105.0,145.0,altitude);
       albedo=mix(albedo,sat.rgb/max(0.001,sat.a),sat.a*blend);
       ids.g=mix(ids.g,1.0-sat.a,blend);
     }
     vec3 detail=address(uv,u_nearGrid,t_nearMap,textureSize(t_nearImage,0));
     if(detail.z>0.0){
       vec4 sat=textureLod(t_nearImage,detail.xy,0.0);
       float blend=1.0-smoothstep(125.0,180.0,altitude);
       albedo=mix(albedo,sat.rgb/max(0.001,sat.a),sat.a*blend);
       ids.g=mix(ids.g,1.0-sat.a,blend);
     }
#endif
     float day=dot(n,sun);
     vec3 relative=ray*terrain;
     vec3 slopeNormal=cross(dFdx(relative),dFdy(relative));
     vec3 normal=dot(slopeNormal,slopeNormal)>1e-30?normalize(slopeNormal):n; if(dot(normal,n)<0.0)normal=-normal;
     float sphereWeight=orbitSphereWeight(altitude);
     if(sphereWeight>0.0 && day>-0.02 && ids.g<0.999){
         float footprint=max(length(dFdx(n)),length(dFdy(n)))*R;
         vec3 reliefNormal=groundNormal(uv,n,clamp(footprint,5.0,100.0));
         normal=normalize(normal+sphereWeight*(reliefNormal-n));
     }
     // At eye level adjacent pixels can be millimetres apart. Measure slopes
     // across a terrain sample instead of amplifying depth quantization.
#ifndef ORBIT_VIEW
     if(u_moonView<0.5 && u_clearance<10.0 && ids.g<0.999)
         normal=groundNormal(uv,n,clamp(max(length(dFdx(relative)),length(dFdy(relative))),0.03,0.25));
#endif
     float shadow=1.0;
     if(u_options.x>0.5 && u_options.z>0.5 && day>0.0){
       float local=1.0-smoothstep(140.0,320.0,altitude);
       float vol=u_options.y*(1.0-smoothstep(160.0,210.0,altitude));
       float low=0.0;
       if(local>0.0){float d=hit(p,sun,R+mix(3.5,4.0,vol)).y;
           if(d>0.0)low=cloudCoverage(globeUV(normalize(p+sun*d)));}
       float d=hit(p,sun,R+mix(12.0,9.0,vol)).y;
       float high=d>0.0?cloudCoverage(globeUV(normalize(p+sun*d))):0.0;
       float thin=0.8*local*low+1.9*high;
       float thick=1.6*low*smoothstep(0.0,0.36,low)+1.75*high*smoothstep(0.12,0.63,high);
       shadow=exp(-mix(thin,thick,vol)/max(0.24,day));
     }
#ifndef ORBIT_VIEW
     if(altitude<250.0 && day>0.005 && day<0.58 && ids.g<0.5){
       for(int j=0;j<5;j++){
         vec3 q=p+sun*(0.35*exp2(float(j)));
         float obstruction=heightKm(globeUV(normalize(q)))-(length(q)-R);
         shadow*=1.0-0.48*smoothstep(0.015,0.14,obstruction);
       }
     }
#endif
     float horizonDip=sqrt(max(0.0,2.0*(length(p)-R)/R));
     float diffuse=max(0.0,dot(normal,sun))*smoothstep(-0.006,0.006,day+horizonDip);
     col=albedo*(0.035+0.19*smoothstep(-0.035,0.14,day)+1.2*diffuse*shadow);
     vec3 emission=albedo*vec3(1,0.61,0.29)*pow(ids.r,2.2)*3.0*(1.0-smoothstep(-0.18,0.025,day));
     col+=emission/(1.0+max(emission.r,max(emission.g,emission.b)));
     animatedWater=u_waterQuality>=0.0 && ids.g>0.001;
     if(animatedWater){
         float footprint=max(length(dFdx(relative)),length(dFdy(relative)));
         col=OceanSurface(col,ids.g,p,sun,-ray,shadow,eye,relative,uv,footprint);
     }

   }
   if(moonForeground)terrain=lunar.x;
   if(air.y>0.0 && (!moonForeground || max(0.0,air.x)<terrain))
       col=u_cachedAir&&!moonForeground?applyCachedAir(col,UV,eye,ray,terrain,sun):ThroughAir(col,eye,ray,terrain,sun);
   if(u_options.x>0.5){
#ifdef ORBIT_VIEW
      vec4 upper=deck(eye,ray,sun,terrain,12.0,0.0,0.0);
      col=mix(col,upper.rgb,upper.a);
#else
      float local=1.0-smoothstep(140.0,320.0,altitude);
      float vol=u_options.y*(1.0-smoothstep(160.0,210.0,altitude));
      if(vol<1.0){
          vec4 lower=deck(eye,ray,sun,terrain,3.5,local,vol);
          vec4 upper=deck(eye,ray,sun,terrain,12.0,local,vol);
          if(altitude>12.0){col=mix(col,lower.rgb,lower.a);col=mix(col,upper.rgb,upper.a);}
          else {col=mix(col,upper.rgb,upper.a);col=mix(col,lower.rgb,lower.a);}
      }
      if(vol>0.0){
          
              if(u_separate){
              vec4 layer=reconstructCloud(UV,terrain,FRAGCOORD.xy,eye,ray,vol);col=col*(1.0-layer.a)+layer.rgb;
          }else{
              vec4 layer=volume(eye,ray,sun,terrain,vol,FRAGCOORD.xy);
              col=mix(col,layer.rgb,layer.a);
          }
      }
#endif
   }
   if(u_markerSize>0.0 && earthSurface){
      float radius=length(normalize(eye+ray*terrain)-u_marker)/(3.3*u_markerSize);
      if(radius<1.0){
         vec2 atlasSize=vec2(textureSize(t_label,0));
         float mask=textureLod(t_label,vec2(0.5+radius*0.25*atlasSize.y/atlasSize.x,0.75),0.0).a;
         col=mix(col,vec3(0.035,1.0,0.18),mask);
      }
   }
   vec4 rect=u_labelRect;
   if(rect.z>0.0){
      vec2 st=(screen_xy.xy-rect.xy)/rect.zw+0.5;
      if(inside(st)){vec4 text=textureLod(t_label,vec2(st.x,0.5*(1.0-st.y)),0.0);col=col*(1.0-text.a)+text.rgb;}
   }
   
    vec3 hdr=max(col,vec3(0.0));
    // Neutral toe and shoulder in linear light, then encode for the GLES canvas.
    float peak=max(hdr.r,max(hdr.g,hdr.b));
    if(peak>0.76){float mapped=1.0-0.0576/(peak+0.24-0.76);hdr*=mapped/peak;}
    COLOR=vec4(mix(hdr*12.92,1.055*pow(hdr,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),hdr)),u_writeStatic&&animatedWater?0.0:1.0);
   }
}

