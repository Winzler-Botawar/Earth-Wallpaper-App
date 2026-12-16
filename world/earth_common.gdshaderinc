uniform vec3 u_eye;
uniform float u_clearance;
uniform float u_moonView;
uniform vec3 u_moonEye;
uniform float u_waterQuality;
uniform float u_caustics;
uniform vec3 u_fwd;
uniform vec3 u_right;
uniform vec3 u_up;
uniform vec3 u_sun;
uniform vec3 u_marker;
uniform vec4 u_options;
uniform vec4 u_nearGrid;
uniform vec4 u_orbitGrid;
uniform vec4 u_marble;
uniform vec4 u_labelRect;
uniform float u_markerSize;
uniform float u_sidereal;
uniform float u_snapshot;
uniform sampler2D t_solar : filter_linear, repeat_disable;
uniform float u_cloudBudget;
uniform float u_terrainRate;
float terrainRate(){
    return u_moonView>0.5?1.0:clamp(u_terrainRate,1.0,4.0);
}
uniform int u_irMask;
uniform sampler2DArray t_day : filter_linear_mipmap, repeat_disable;
uniform sampler2DArray t_lights : filter_linear_mipmap, repeat_disable;
uniform sampler2DArray t_stars : filter_linear_mipmap, repeat_disable;
uniform sampler2DArray t_marbleDay : filter_linear_mipmap, repeat_disable;
uniform sampler2DArray t_regionalIR : filter_linear_mipmap, repeat_disable;
uniform sampler2D t_nearImage : filter_linear, repeat_disable;
uniform sampler2D t_nearMap : filter_nearest, repeat_disable;
uniform sampler2D t_orbitMap : filter_nearest, repeat_disable;
uniform sampler2D t_orbitImage : filter_linear, repeat_disable;
uniform sampler2D t_dem : filter_linear, repeat_disable;
uniform float u_useGroundBounds;
uniform sampler2D t_label : filter_linear, repeat_disable;
  const float R=6371.0;
 uniform sampler2D t_depth : filter_nearest, repeat_disable;
 float cachedDistance(vec2 uv){
    uvec4 bytes=uvec4(round(textureLod(t_depth,uv,0.0)*255.0));
    return uintBitsToFloat(bytes.r|(bytes.g<<8u)|(bytes.b<<16u)|(bytes.a<<24u));
 }
 const float earthPi=3.14159265;
 vec2 globeUV(vec3 n) { return vec2(0.5+atan(-n.x,n.z)/(2.0*earthPi),0.5-asin(clamp(n.y,-1.0,1.0))/earthPi); }
 vec2 hit(vec3 eye,vec3 ray,float radius) {
   float a=-dot(eye,ray); vec3 foot=eye+ray*a;
   float d=radius*radius-dot(foot,foot);
   if(d<0.0) return vec2(1e8,-1e8);
   float chord=sqrt(d); return vec2(a-chord,a+chord);
 }
 bool inside(vec2 p) {return all(greaterThanEqual(p,vec2(0))) && all(lessThan(p,vec2(1)));}
 vec2 mercator(vec2 uv){
    float lat=(0.5-uv.y)*earthPi;
    return vec2(uv.x,0.5-log(tan(0.785398163+0.5*clamp(lat,-1.484423,1.484423)))/(2.0*earthPi));
 }
 vec3 address(vec2 uv,vec4 grid,sampler2D pageMap,ivec2 atlasSize){
    if(grid.z<1.0||abs(uv.y-0.5)>0.472506)return vec3(0);
    vec2 world=mercator(uv)*grid.z, index=floor(world)-grid.xy;
    index.x=mod(index.x,grid.z);
    if(any(lessThan(index,vec2(0)))||any(greaterThanEqual(index,vec2(textureSize(pageMap,0)))))return vec3(0);
    ivec4 entry=ivec4(texelFetch(pageMap,ivec2(index),0)*255.0+0.5);
    if(entry.a==0)return vec3(0);
    float side=exp2(float((entry.a&15)-1));
    vec2 origin=vec2(ivec2(entry.r+((entry.b&15)<<8)+(((entry.a>>4)&1)<<12),entry.g+((entry.b>>4)<<8)+(((entry.a>>5)&1)<<12)));
    return vec3((origin+clamp(fract(world)*side,vec2(0.5),vec2(side-0.5)))/vec2(atlasSize),1);
 }
 vec3 geoUV(vec2 uv){
    float x=2.0*fract(uv.x);return vec3(fract(x),uv.y,floor(x));
 }
 float heightKm(vec2 uv) {
   vec2 rg=textureLod(t_lights,geoUV(uv),0.0).ba;
   float base=(rg.r*256.0+rg.g)*0.51;
   if(uv.x>0.738 && uv.x<0.746 && uv.y>0.338 && uv.y<0.350){
       vec2 peak=(mercator(uv)*1024.0-vec2(757,427))*0.25;
       if(inside(peak)){
           vec2 dem=textureLod(t_lights,vec3(peak,2),0.0).ba;
           float edge=min(min(peak.x,1.0-peak.x),min(peak.y,1.0-peak.y));
           base=mix(base,(dem.r*256.0+dem.g)*0.51,smoothstep(0.0,1.0,18.0*edge));
       }
   }
#ifndef ORBIT_VIEW
   vec3 t=address(uv,u_nearGrid,t_nearMap,textureSize(t_dem,0));
   if(t.z>0.0){vec3 d=textureLod(t_dem,t.xy,0.0).rgb*255.0;
       return max(base,clamp((d.r*256.0+d.g+d.b/256.0-32768.0)*0.001,0.0,8.9));}
#endif
   return base;
 }
 vec3 groundNormal(vec2 uv,vec3 radial,float sampleKm){
    vec3 east=vec3(-radial.z,0.0,radial.x);
    float cosLat=length(east);
    if(cosLat<0.0001)return radial;
    east/=cosLat;
    vec3 north=cross(east,radial);
    vec2 du=vec2(sampleKm/(2.0*earthPi*R*cosLat),0.0);
    vec2 dv=vec2(0.0,sampleKm/(earthPi*R));
    float dx=heightKm(uv+du)-heightKm(uv-du);
    float dy=heightKm(uv-dv)-heightKm(uv+dv);
    return normalize(radial-(east*dx+north*dy)/(2.0*sampleKm));
 }
 // The UI stores the requested height. Sample the very same relief used for
 // intersections so newly resident DEM pages also move the surface camera.
 vec4 cameraPose(){
    if(u_moonView>0.5 || u_clearance>=10.0)return vec4(u_eye,u_clearance);
    vec3 n=normalize(u_eye);
    float lift=clamp((10.0-u_clearance)/9.5,0.0,1.0);
    float altitude=u_clearance+lift*(heightKm(globeUV(n))+0.0017);
    return vec4(n*(R+altitude),altitude);
 }
 // Rationalized radial change preserves millimetres in near-ground distances.
 float groundRayHeight(float t,float altitude,float inward,float radius,float eyeRadius){
    return altitude+t*(t-2.0*inward)/(radius+eyeRadius);
 }
#ifndef ORBIT_VIEW
 // Each maximum covers this cell and its eight neighbours. Along a ray
 // outside the solid Earth, angular travel is at most distance/(R-1).
 // The cosine term bounds the longitude change even on poleward rays.
 float clearGroundStep(vec2 uv,float height,float radialDistance,float limit,bool coarse){
    float rows=coarse?256.0:512.0;
    float angle=earthPi/rows;
    float latitude=abs(0.5-uv.y)*earthPi;
    float reach=0.98*(R-1.0)*angle*max(0.0,cos(latitude+angle));
    ivec2 cell=ivec2(int(fract(uv.x)*2.0*rows),int(min(uv.y*rows,rows-1.0)));
    int column=cell.x/4+(coarse?256:0);
    float code=texelFetch(t_solar,ivec2(column,128+cell.y),0)[cell.x%4];
    float ceiling=code>=254.5?132.0:code*0.04+0.025;
    float gap=height-ceiling;
    if(gap<=0.0)return 0.0;
    // First intersection with the ceiling sphere. Use the stable form of
    // the quadratic so a grazing ray can safely jump almost to its root.
    float c=gap*(2.0*R+height+ceiling);
    float inward=-radialDistance;
    float disc=inward*inward-c;
    if(inward>0.0 && disc>=0.0)reach=min(reach,c/(inward+sqrt(disc)));
    return min(limit,reach);
 }
#endif
 float groundDistance(vec3 eye,vec3 ray,float altitude,float shellEnd){
    float inward=-dot(eye,ray);
    float c=altitude*(2.0*R+altitude), disc=inward*inward-c;
    float end=shellEnd;
    bool sea=inward>0.0 && disc>=0.0;
    if(sea)end=min(end,c/(inward+sqrt(disc)));
    float eyeRadius=length(eye);
    float t=0.0,radius=eyeRadius,height=altitude;
    vec2 uv=globeUV(eye/eyeRadius);
    float gap=height-heightKm(uv);
    int skips=0,steps=0;
    float rate=terrainRate();
    for(int i=0;i<236;i++){
        float radialDistance=t-inward;
        float radial=radialDistance/radius;
        float stepKm=clamp(gap/max(0.12,-radial+0.35),0.0001+0.24*t,max(0.03,0.55*t));
        bool skipped=false;
#ifndef ORBIT_VIEW
        if(u_useGroundBounds>0.5 && skips<12 && gap>0.12 && stepKm<end-t){
            float clear=clearGroundStep(uv,height,radialDistance,end-t,true);
            if(clear<1.6*stepKm)clear=clearGroundStep(uv,height,radialDistance,end-t,false);
            if(clear>1.6*stepKm){
                stepKm=clear;
                skips++;
                skipped=true;
            }
        }
#endif
        if(!skipped){
            if(steps++>=56*int(rate))break;
            stepKm/=rate;
        }
        float next=min(end,t+stepKm);
        if(skipped && next>=end)break;
        vec3 probe=eye+ray*next;
        radius=length(probe);
        uv=globeUV(probe/radius);
        height=groundRayHeight(next,altitude,inward,radius,eyeRadius);
        gap=height-heightKm(uv);
        if(!skipped && gap<=0.00003/rate){
            float lo=t,hi=next;
            for(int j=0;j<12;j++){
                if(j>=10+int(log2(rate)) || hi-lo<0.00004/rate || hi==lo)break;
                float mid=0.5*(lo+hi);
                vec3 p=eye+ray*mid;
                float r=length(p);
                if(groundRayHeight(mid,altitude,inward,r,eyeRadius)>heightKm(globeUV(p/r)))lo=mid;
                else hi=mid;
            }
            return 0.5*(lo+hi);
        }
        if(next>=end)break;
        t=next;
    }
    return sea?end:1e8;
 }
 float orbitSphereWeight(float altitude){
    return smoothstep(3000.0,9000.0,altitude);
 }
 float terrainGap(vec3 position,float relief){
    float radius=length(position);
    return radius-R-relief*heightKm(globeUV(position/radius));
 }
 // The near endpoint is above ground and the far endpoint is on or below it.
 float refineSurface(vec3 eye,vec3 ray,float nearT,float farT,float relief){
    float rate=terrainRate();
    for(int j=0;j<14;j++){
        if(j>=12+int(log2(rate)) || farT-nearT<0.002/rate)break;
        float mid=0.5*(nearT+farT);
        if(terrainGap(eye+ray*mid,relief)>0.0)nearT=mid;
        else farT=mid;
    }
    return 0.5*(nearT+farT);
 }
 float terrainDistance(vec3 eye,vec3 ray,vec2 shell,float eyeAltitude){
    if(shell.y<=0.0)return 1e8;
#ifndef ORBIT_VIEW
    if(u_moonView<0.5 && u_clearance<10.0)return groundDistance(eye,ray,eyeAltitude,shell.y);
#endif
    vec2 sea=hit(eye,ray,R);
    bool crossesSea=sea.x>0.0 && sea.x<1e7;
    float relief=1.0-orbitSphereWeight(u_moonView>0.5?length(eye)-R:eyeAltitude);
    if(relief<=0.0)return crossesSea?sea.x:1e8;
    float end=crossesSea?sea.x:min(shell.y,-dot(eye,ray));
    vec2 reliefShell=relief<1.0?hit(eye,ray,R+9.0*relief):shell;
    if(reliefShell.y<=0.0)return 1e8;
    end=min(end,reliefShell.y);
    float t=max(0.0,reliefShell.x),previous=t;
    float rate=terrainRate();
    for(int i=0;i<48;i++){
        if(i>=12*int(rate))break;
        vec3 p=eye+ray*t;
        float gap=terrainGap(p,relief);
        if(gap<0.0)return refineSurface(eye,ray,previous,t,relief);
        if(gap<=max(0.002,min(0.12,t*0.00005))/rate){
            float estimate=min(end,t+gap/max(0.035,-dot(normalize(p),ray)));
            return mix(t,estimate,0.5);
        }
        previous=t;
        t=min(end,t+max(0.012,0.85*gap/max(0.035,-dot(normalize(p),ray)))/rate);
        if(t<=previous+0.0003)break;
    }
    if(crossesSea || terrainGap(eye+ray*end,relief)<=0.0)return refineSurface(eye,ray,previous,end,relief);
    return 1e8;
 }

// Sample one footprint through all overlapping maps. Regional UVs have a
// different scale from global UVs; deriving their mip inside a per-pixel
// map switch gives undefined gradients on quads crossing a satellite edge.
float cloudMap(vec3 coord,vec2 scale,vec2 dx,vec2 dy,float lod){
    if(lod>=0.0)return textureLod(t_regionalIR,coord,lod).r;
    return textureGrad(t_regionalIR,coord,dx*scale,dy*scale).r;
}

float cloudMosaic(vec2 uv,vec2 dx,vec2 dy,float lod){
    vec2 deg=(uv-0.5)*vec2(360.0,-180.0);
    float latMargin=70.0-abs(deg.y);
    float westWeight=0.0,eastWeight=0.0;
    if((u_irMask&8)!=0)
        westWeight=smoothstep(0.0,1.0,min(latMargin,70.0-abs(deg.x)));
    if((u_irMask&16)!=0)
        eastWeight=smoothstep(0.0,1.0,min(latMargin,min(deg.x+35.5,118.5-deg.x)));

    // The western regional page has priority in the overlap. Only its
    // outer degree blends with the next available page at the same location.
    float coverage=0.0;
    if(westWeight<1.0){
        if(eastWeight<1.0)
            coverage=cloudMap(vec3(uv*vec2(1.0,0.5),2.0),vec2(1.0,0.5),dx,dy,lod);
        if(eastWeight>0.0){
            vec2 st=(deg+vec2(35.5,-70.0))/vec2(154.0,-140.0);
            float east=cloudMap(vec3(st,1.0),vec2(360.0/154.0,180.0/140.0),dx,dy,lod);
            coverage=mix(coverage,east,eastWeight);
        }
    }
    if(westWeight>0.0){
        vec2 st=(deg+vec2(70.0,-70.0))/vec2(140.0,-140.0);
        float west=cloudMap(vec3(st,0.0),vec2(360.0/140.0,180.0/140.0),dx,dy,lod);
        coverage=mix(coverage,west,westWeight);
    }
    return coverage;
}

float cloudCoverage(vec2 uv){
    vec2 dx=dFdx(uv),dy=dFdy(uv);
    dx.x-=round(dx.x);dy.x-=round(dy.x);
    return cloudMosaic(uv,dx,dy,-1.0);
}

float volumeCoverage(vec2 uv,float lod){
    return cloudMosaic(uv,vec2(0.0),vec2(0.0),lod);
}

float sat(float v){return clamp(v,0.0,1.0);}
const vec3 Rayleigh=vec3(0.0058,0.0135,0.0331);
const float Aerosol=0.007; const float AirRadius=6471.0;
vec3 CityAirLight(vec3 radial,float h,float daylight){
    float lod=clamp(log2(1.0+h*0.65),0.0,5.0);
    float city=textureLod(t_lights,geoUV(globeUV(radial)),lod).r;
    return vec3(1.0,0.61,0.29)*(0.22*pow(city,2.2)*(1.0-smoothstep(-0.18,0.025,daylight))*exp(-h/3.5));
}
vec3 SunAtAltitude(float r, float h, float mu)
{

    float horizon = -sqrt(sat(h * (r + R) / (r*r)));
    float visible = smoothstep(horizon-0.0047, horizon+0.0047, mu);

    if(visible<=0.0)return vec3(0);
    float x=mu<0.0 ? 256.0+255.0*clamp(-mu/(0.0047-horizon),0.0,1.0)
                     : 255.0*sqrt(clamp(mu,0.0,1.0));
    float y=127.0*sqrt(clamp(h/100.0,0.0,1.0));
    return visible*textureLod(t_solar,(vec2(x,y)+0.5)/vec2(textureSize(t_solar,0)),0.0).rgb;

}

vec3 SolarTransmission(vec3 position,vec3 sun)
{
    float r=length(position), h=max(0.0,r-R);
    return SunAtAltitude(r,h,dot(position,sun)/r);
}

void AirAlongRay(vec3 eye,vec3 ray,float limit,vec3 sun,
                 out vec3 transmission,out vec3 radiance)
{
    transmission=vec3(1.0); radiance=vec3(0.0);
    float closest = -dot(eye,ray);
    vec3 foot = eye + closest*ray;
    float chord2 = AirRadius*AirRadius - dot(foot,foot);
    if (chord2 <= 0.0) return;
    float chord = sqrt(chord2);
    float start = max(0.0,closest-chord), end = min(limit,closest+chord);
    if (end <= start) return;
    float mu = clamp(dot(ray,sun),-1.0,1.0);
    float phaseR = 0.75*(1.0+mu*mu);
    const float g = 0.73;
    float phaseM = (1.0-g*g) * pow(max(0.05,1.0+g*g-2.0*g*mu),-1.5);

    float split = clamp(closest,start,end);
    // Concentrate samples near the lowest point of the sightline, where
    // aerosols change rapidly. A nadir ray uses all eight near its endpoint.
    float fraction = (split-start)/(end-start);
    float leftSteps = clamp(round(8.0*fraction),0.0,8.0);
    if (split>start && split<end) leftSteps=clamp(leftSteps,1.0,7.0);
    float t0 = start;
     for(int i=0;i<8;i++)
    {
        float u = 1.0-float(i+1)/max(1.0,leftSteps);
        float v = (float(i+1)-leftSteps)/max(1.0,8.0-leftSteps);
        float t1 = float(i)<leftSteps ? split-(split-start)*u*u : split+(end-split)*v*v;
        vec3 p = eye+ray*((t0+t1)*0.5);
        float r=length(p);
        float h=max(0.0,r-R);
        vec2 density=exp(-h/vec2(8.0,1.4));
        vec3 molecular=Rayleigh*density.x;
        float haze=Aerosol*density.y;
        vec3 radial=p/r;
        float daylight=dot(radial,sun);
        vec3 extinction = molecular+haze;
        vec3 stepT = exp(-extinction*(t1-t0));
        vec3 scattering = (molecular*phaseR+haze*0.90*phaseM)/max(extinction,vec3(1e-8));
        radiance += transmission*(1.0-stepT)*scattering*(0.008+0.62*SunAtAltitude(r,h,daylight));
        if (h<22.0 && daylight<0.025)
        {
            vec3 scatteredFraction=(molecular*0.45+haze*0.90)/max(extinction,vec3(1e-8));
            radiance+=transmission*(1.0-stepT)*scatteredFraction*CityAirLight(radial,h,daylight);
        }
        transmission *= stepT;
        t0=t1;
    }
}

vec3 ThroughAir(vec3 background,vec3 eye,vec3 ray,float limit,vec3 sun)
{
    vec3 transmission,radiance;
    AirAlongRay(eye,ray,limit,sun,transmission,radiance);
    return background*transmission+radiance;
}

// Wave phase is in radians, distances in km. Integer cycle counts make the
// 8192-second shader clock wrap without moving a crest.
vec3 oceanBand(vec3 p,vec3 dir,vec3 crosswind,float wavelength,float steepness,
               float cycles,float clockAngle,float footprint){
    float resolve=1.0-smoothstep(0.12,0.50,footprint/wavelength);
    // Integer wave vectors repeat across a 16 km cell. Neighbouring cells
    // join in both slope and animation phase, even for metre-scale ripples.
    vec3 k=round(dir*(16.0/wavelength));
    vec3 lateral=round(crosswind*(16.0/wavelength));
    vec3 bendK=round(0.19*lateral+0.07*k);
    vec3 groupK=round(0.11*lateral-0.16*k);
    vec3 cell=p*(6.2831853/16.0);
    float bend=dot(cell,bendK)-clockAngle*13.0;
    float group=dot(cell,groupK)+clockAngle*7.0;
    float phase=dot(cell,k)+1.45*sin(bend)-clockAngle*cycles;
    vec3 crestDir=dir+1.45*cos(bend)*(0.19*crosswind+0.07*dir);
    return steepness*resolve*(0.67+0.33*sin(group))*cos(phase)*crestDir;
}

// Bottom lighting in linear colour. Distances in the world are kilometres,
// while refraction and optical attenuation below use metres.
vec3 submergedBottom(vec3 ground,vec3 up,vec3 normal,vec3 eye,vec3 sun,vec3 localKm,
                     vec2 uv,float water,float light,float direct,float footprint){
    vec2 packedDepth=textureLod(t_lights,vec3(fract(uv.x),uv.y,2.0),0.0).rg;
    float code=uv.x<0.5?packedDepth.r*255.0:packedDepth.g*255.0;
    float meters=max(0.45,code*code/(2.4*2.4)*water);
    vec3 body=vec3(0.018,0.085,0.108)*light;
    if(meters>=80.0)return body;

    vec3 sight=refract(-eye,normal,1.0/1.333);
    vec3 beam=refract(-sun,normal,1.0/1.333);
    float viewPath=meters/max(0.28,-dot(sight,up));
    float sunPath=meters/max(0.28,-dot(beam,up));
    vec3 transmitted=exp(-vec3(0.19,0.067,0.044)*(viewPath+sunPath));
    // All phase vectors have integer cycle counts per 16 km. Rebasing the
    // camera therefore preserves the bottom pattern as the observer moves.
    vec3 bed=(localKm+0.001*sight*viewPath)*(6.2831853/16.0);
    float sand=0.5+0.5*sin(dot(bed,vec3(37,13,65))+1.6*sin(dot(bed,vec3(-21,54,12))));
    float ripple=sin(dot(bed,vec3(860,-975,754))+2.0*sin(dot(bed,vec3(137,115,-46))));
    sand+=0.12*ripple*(1.0-smoothstep(0.001,0.004,footprint));
    vec3 floorColor=mix(vec3(0.13,0.16,0.10),vec3(0.56,0.49,0.31),sand)*light+0.18*ground;
    float resolve=1.0-smoothstep(0.012,0.18,footprint);
    if(u_caustics>0.0 && direct>0.0 && resolve>0.0 && meters<35.0){
        vec3 phase=bed-0.001*beam*sunPath*(6.2831853/16.0);
        float t=u_options.w*(6.2831853/8192.0);
        float frequency=clamp(0.16/max(footprint,0.0008),0.8,200.0)*16.0;
        vec3 k=round(normalize(vec3(0.72,-0.37,0.59))*frequency);
        vec3 j=round(normalize(vec3(-0.24,0.65,0.72))*frequency);
        vec3 q=round(normalize(vec3(0.39,0.81,-0.44))*frequency*0.73);
        vec3 w=vec3(dot(phase,k),dot(phase,j),dot(phase,q));
        vec3 waves=sin(w+0.8*sin(w.yzx+t*vec3(0.16,-0.19,0.13)*frequency)+t*vec3(0.24,-0.20,0.15)*frequency);
        float ridge=1.0-smoothstep(0.02,0.24,abs(waves.x+waves.y+0.7*waves.z));
        float strength=resolve*direct*(1.0-smoothstep(15.0,35.0,meters));
        floorColor*=1.0+strength*u_caustics*(ridge-0.08)*1.65;
    }
    return mix(body,floorColor,transmitted*(1.0-smoothstep(55.0,80.0,meters)));
}

vec3 OceanSurface(vec3 ground,float water,vec3 world,vec3 sun,vec3 eye,float sunlight,
                  vec3 origin,vec3 relative,vec2 uv,float footprint){
    vec3 up=normalize(world);
    vec3 p=mod(origin,vec3(16.0))+relative;
    vec3 normal=up;
#ifndef ORBIT_VIEW
    if(footprint<0.09){
        float clockAngle=u_options.w*(6.2831853/8192.0);
        vec3 wind=vec3(0.80,0.36,0.48);
        vec3 across=vec3(-0.60,0.48,0.64);
        vec3 slope=oceanBand(p,wind,across,0.18,0.053,763.0,clockAngle,footprint);
        slope+=oceanBand(p,0.8*wind+0.6*across,across,0.058,0.047,1350.0,clockAngle,footprint);
        if(u_waterQuality>=1.0 && footprint<0.010){
            slope+=oceanBand(p,0.92*wind-0.39*across,across,0.019,0.041,2347.0,clockAngle,footprint);
            slope+=oceanBand(p,0.57*wind+0.82*across,wind,0.007,0.032,3860.0,clockAngle,footprint);
        }
        if(u_waterQuality>=2.0 && footprint<0.002){
            slope+=oceanBand(p,0.97*wind+0.24*across,across,0.0031,0.028,5812.0,clockAngle,footprint);
            slope+=oceanBand(p,0.72*wind-0.69*across,wind,0.00095,0.035,10494.0,clockAngle,footprint);
            if(footprint<0.00015)
                slope+=oceanBand(p,0.65*wind+0.76*across,wind,0.00028,0.027,19350.0,clockAngle,footprint);
        }
        normal=normalize(up-(slope-up*dot(up,slope))*smoothstep(0.0,1.0,water));
    }
#endif
    float nv=max(0.015,dot(normal,eye));
    float daylight=dot(up,sun);
    float nl=sat(dot(normal,sun));
    float facing=sat(nv);
    float fresnel=0.0204+0.9796*pow(1.0-facing,5.0);
    float skyDay=smoothstep(-0.095,0.16,daylight);
    float skyHeight=sat(dot(reflect(-eye,normal),up));
    vec3 skyColor=mix(vec3(0.46,0.58,0.68),vec3(0.105,0.26,0.48),sqrt(skyHeight))*skyDay;
    vec3 reflected=reflect(-eye,normal);
    float dusk=1.0-smoothstep(0.01,0.28,abs(daylight));
    skyColor+=vec3(0.65,0.19,0.055)*dusk*skyDay*pow(sat(dot(reflected,sun)),4.0)*(1.0-skyHeight);
    skyColor+=vec3(0.0008,0.0013,0.0022);
#ifndef ORBIT_VIEW
    if(u_waterQuality>=2.0 && footprint<0.010){
        // Trace the sky seen in the water, including the warm atmospheric path
        // at sunset. Fold below-horizon microfacet directions onto the sky.
        vec3 skyRay=normalize(reflected+up*max(0.0,0.012-dot(reflected,up)));
        vec3 transmission,radiance;
        AirAlongRay(world+up*0.003,skyRay,1e8,sun,transmission,radiance);
        skyColor=mix(skyColor,radiance+vec3(0.0008,0.0013,0.0022)*transmission,
                     1.0-smoothstep(0.003,0.010,footprint));
    }
#endif
    vec3 specular=vec3(0.0);
    if(daylight>0.0 && nl>0.0)
    {
        vec3 h=normalize(eye+sun);
        float nh=sat(dot(normal,h));
        float vh=sat(dot(eye,h));
        // Unresolved slopes broaden the sun glitter into a smooth orbital glint.
        float alpha=mix(mix(0.105,0.063,0.5*u_waterQuality),0.145,smoothstep(0.0005,0.06,footprint));
        float a2=alpha*alpha;
        float d=1.0-(1.0-a2)*nh*nh;
        float distribution=a2/(3.14159265*d*d);
        float visibility=0.5/max(0.001,nl*sqrt(a2+(1.0-a2)*nv*nv)+nv*sqrt(a2+(1.0-a2)*nl*nl));
        float sunF=0.0204+0.9796*pow(1.0-vh,5.0);
        specular=SolarTransmission(up*R,sun)*(sunlight*nl*distribution*visibility*sunF*1.7);
    }
    vec3 body=ground;
#ifndef ORBIT_VIEW
    float closeWater=1.0-smoothstep(70.0,180.0,length(u_eye)-R);
    float depthLight=0.035+0.85*max(0.0,daylight)*sunlight;
    if(closeWater>0.0){
        vec3 submerged=submergedBottom(ground,up,normal,eye,sun,p,uv,water,depthLight,
                                       sunlight*smoothstep(0.015,0.30,daylight),footprint);
        body=mix(ground,submerged,closeWater);
    }
#endif
    return mix(ground,body*(1.0-fresnel)+skyColor*fresnel+specular,water);
}



    vec4 CloudFace(vec4 x,vec4 y,float z)
   {
    vec4 d=x*(y+33.33)+y*(z+33.33)+z*(x+33.33);
    return fract(((x+d)+(y+d))*(z+d));
   }
   float CloudNoise(vec3 p)
   {
    vec3 cell=floor(p), f=fract(p);
    f=f*f*(3.0-2.0*f);
    vec3 lo=fract(cell*0.1031), hi=fract((cell+1.0)*0.1031);
    vec4 x=vec4(lo.x,hi.x,lo.x,hi.x);
    vec4 y=vec4(lo.y,lo.y,hi.y,hi.y);
    vec4 nearFace=CloudFace(x,y,lo.z), farFace=CloudFace(x,y,hi.z);
    vec4 v=mix(nearFace,farFace,f.z);
    return mix(mix(v.x,v.y,f.x),mix(v.z,v.w,f.x),f.y);
   }

// The live and still passes share a density profile. The still pass also traces
// toward the Sun and resolves relief in the cloud tops.
float topHeight(vec3 n,float c,bool still){
    float h=mix(4.3,13.0,c);
    return still?clamp(h+(CloudNoise(n*(R*0.085))-0.5)*4.0*smoothstep(0.025,0.40,c),3.6,13.0):h;
}
float densityAt(vec3 p,float c,float h,float top,float stride){
    float base=mix(2.6,1.2,c);
    float profile=smoothstep(base,base+0.85,h)*(1.0-smoothstep(top-1.8,top,h));
    if(profile<=0.0||c<0.025)return 0.0;
    float coarse=1.0-smoothstep(9.0,12.0,stride),fine=1.0-smoothstep(2.5,4.0,stride);
    float structure=0.5;
    if(coarse>0.001)structure+=0.68*coarse*(CloudNoise(p*0.10)-0.5);
    if(fine>0.001)structure+=0.32*fine*(CloudNoise(p*0.34)-0.5);
    return clamp((c*1.1+structure*0.70-0.43)*2.0,0.0,1.0)*c*profile;
}
vec4 deck(vec3 eye,vec3 ray,vec3 sun,float limit,float height,float local,float vol){
    bool low=height<4.0;if(low&&local<=0.0)return vec4(0);
    vec2 times=hit(eye,ray,R+height);float t=times.x>0.0?times.x:times.y;
    if(t<=0.0||t>=limit)return vec4(0);
    vec3 p=eye+ray*t,n=normalize(p);
    float c=cloudCoverage(globeUV(n)),v=c;
    if(c==0.0)return vec4(0);
    if(local>0.0){float noise=0.68*CloudNoise(n*(R*0.08))+0.32*CloudNoise(n*(R*0.34));
        v=mix(c,clamp(c+(noise-0.5)*0.65,0.0,1.0)*smoothstep(0.015,0.22,c),local);}
    float alpha=(1.0-exp(-(low?0.55*v*local:1.45*v)/max(0.24,abs(dot(n,ray)))))*(1.0-vol);
    if(alpha<0.003)return vec4(0);
    float day=dot(n,sun),lit=smoothstep(-0.16,0.43,day);
    vec3 color=0.018+lit*0.10+SolarTransmission(p,sun)*(0.52+0.36*lit);
    if(day<0.025)color+=0.45*CityAirLight(n,height,day);
    if(low)color*=vec3(0.84,0.88,0.92);
    return vec4(ThroughAir(color,eye,ray,t,sun),alpha);
}
vec4 volume(vec3 eye,vec3 ray,vec3 sun,float limit,float weight,vec2 pixel){
    vec2 outer=hit(eye,ray,R+13.0),inner=hit(eye,ray,R+1.2);
    float first=max(0.0,outer.x),last=outer.y;
    // Only the near shell is visible when the ray enters the solid Earth.
    vec2 sea=hit(eye,ray,R);
    if(sea.x>0.0&&sea.x<last)last=sea.x;
    float stop=min(limit,last);
    if(first>=stop)return vec4(0);
    float gapStart=last,gapEnd=last;
    if(inner.y>inner.x){gapStart=clamp(inner.x,first,last);gapEnd=clamp(inner.y,first,last);}
    float before=gapStart-first,lengthKm=before+last-gapEnd;
    float visibleKm=min(stop,gapStart)-first+max(0.0,stop-gapEnd);
    if(visibleKm<0.005)return vec4(0);
    bool still=u_snapshot>0.5;
    float budget=clamp(u_cloudBudget,0.625,2.0);
    float spacing=still?0.9:1.5;
    float steps=ceil(clamp(lengthKm*budget/spacing,ceil((still?12.0:8.0)*budget),
                          (still?48.0:32.0)*budget));
    bool detailedTops=still||budget>=1.5;
    bool traceSun=still||budget>=2.0;
    // On grazing rays, concentrate the same budget toward the camera. The
    // schedule ends at the cloud shell, so terrain only clips the last step.
    float nearBias=0.85*smoothstep(35.0,150.0,lengthKm)*(1.0-smoothstep(13.0,25.0,length(eye)-R));
    float stepFraction=1.0/steps;
    float trans=1.0,radiance=0.0,weighted=0.0;
    // Neighbouring grazing rays otherwise cross the density field at the same
    // intervals, producing stripes. Keep the offset fixed across frames and
    // transition back to midpoint sampling on already well-resolved rays.
    uvec2 cell=uvec2(pixel);
    uint hash=(cell.x+cell.y*65537u)*747796405u+2891336453u;
    hash=((hash>>((hash>>28u)+4u))^hash)*277803737u;
    float phase=float((hash^(hash>>22u))>>8u)*(1.0/16777216.0);
    float startKm=0.0,endKm=0.0,stepIndex=0.0;
    for(int i=0;i<97;i++){
        if(startKm>=visibleKm||trans<0.015)break;
        if(startKm>=endKm){
            stepIndex+=1.0;
            float u=stepIndex*stepFraction;
            endKm=stepIndex>=steps?lengthKm:lengthKm*mix(u,u*u,nearBias);
        }
        // A step that straddles the empty inner sphere is sampled on each side.
        float boundary=startKm<before?min(endKm,before):endKm;
        float stride=boundary-startKm;
        float ds=min(stride,visibleKm-startKm);
        float jitter=0.35*smoothstep(1.5,6.0,stride);
        float offset=startKm+(0.5+jitter*(phase-0.5))*ds;
        float t=first+offset+(startKm>=before?gapEnd-gapStart:0.0);
        startKm=boundary;
        phase=fract(phase+0.61803399);
        vec3 p=eye+ray*t,n=normalize(p);float h=length(p)-R;
        if(h<=1.2||h>=13.0)continue;
        // Match the satellite mip to the local step, especially on long rays.
        float lod=clamp(log2(max(1.0,stride*0.36)),0.0,4.0);
        float c=volumeCoverage(globeUV(n),lod);if(c<0.025)continue;
        float top=topHeight(n,c,detailedTops),density=densityAt(p,c,h,top,stride);
        float absorbed=trans*(1.0-exp(-0.52*density*ds));if(absorbed<0.00001)continue;
        float daylight=dot(n,sun),toward=(top-h)/max(0.17,daylight),tau=0.15*density*toward;
        if(traceSun&&daylight>0.0&&absorbed>0.0001){
            vec3 q=p+sun*(0.5*toward);float qc=volumeCoverage(globeUV(normalize(q)),lod);
            float other=qc<0.025?0.0:densityAt(q,qc,length(q)-R,topHeight(normalize(q),qc,true),0.0);
            tau=0.22*mix(density,other,0.7)*toward;
        }
        radiance+=absorbed*(0.25+0.75*exp(-tau));weighted+=absorbed*t;trans-=absorbed;
    }
    float opacity=1.0-trans;if(opacity*weight<0.002)return vec4(0);
    float t=weighted/opacity;vec3 p=eye+ray*t,n=normalize(p);float day=dot(n,sun);
    vec3 light=0.02+0.10*smoothstep(-0.12,0.40,day)+SolarTransmission(p,sun)*radiance/opacity;
    if(day<0.025)light+=0.45*CityAirLight(n,length(p)-R,day);
    return vec4(ThroughAir(light,eye,ray,t,sun),opacity*weight);
}


