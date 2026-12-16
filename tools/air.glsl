shader_type canvas_item;
render_mode unshaded, blend_disabled;
#include "res://earth_common.gdshaderinc"

uniform vec2 u_airSize;
uniform bool u_hasDepth;
uniform sampler2DArray t_airScattering;

// Each sun slice contains paired Rayleigh and aerosol fields for the ground
// and outer-atmosphere boundaries. RGB is radiance and alpha is column length.
void sampleBoundary(vec3 p,vec3 ray,vec3 sun,float nu,bool ground,out vec4 molecular,out vec4 aerosol){
    float r=length(p);
    float h=max(0.0,r-R);
    float horizon=-sqrt(h*(r+R))/r;
    float mu=dot(p,ray)/r;
    float view=sqrt(clamp((mu-horizon)/((ground?-1.0:1.0)-horizon),0.0,1.0))*63.0;
    float height=sqrt(clamp(h/100.0,0.0,1.0))*23.0;
    float daylight=clamp(dot(p,sun)/r,-1.0,1.0);
    float solar=(sign(daylight)*pow(abs(daylight),1.0/3.0)*0.5+0.5)*31.0;
    float angle=(nu*0.5+0.5)*8.0;
    vec2 uv=(vec2(view+(ground?0.0:128.0),height+24.0*floor(solar))+0.5)/vec2(256.0,768.0);
    vec2 nextUV=uv+vec2(0.0,24.0/768.0)*step(solar,30.99999);
    vec2 mieOffset=vec2(64.0/256.0,0.0);
    float layer=floor(angle);
    float nextLayer=min(8.0,layer+1.0);
    float a=fract(angle),s=fract(solar);
    molecular=mix(mix(texture(t_airScattering,vec3(uv,layer)),texture(t_airScattering,vec3(nextUV,layer)),s),
                  mix(texture(t_airScattering,vec3(uv,nextLayer)),texture(t_airScattering,vec3(nextUV,nextLayer)),s),a);
    aerosol=mix(mix(texture(t_airScattering,vec3(uv+mieOffset,layer)),texture(t_airScattering,vec3(nextUV+mieOffset,layer)),s),
                mix(texture(t_airScattering,vec3(uv+mieOffset,nextLayer)),texture(t_airScattering,vec3(nextUV+mieOffset,nextLayer)),s),a);
}

void lookupAir(vec3 eye,vec3 ray,float limit,vec3 sun,out vec3 transmission,out vec3 radiance){
    transmission=vec3(1.0);
    radiance=vec3(0.0);
    vec2 shell=hit(eye,ray,AirRadius);
    float start=max(0.0,shell.x),end=min(limit,shell.y);
    if(end<=start)return;

    vec3 entry=eye+ray*start;
    float height=max(0.0,length(entry)-R);
    float inward=-dot(entry,ray);
    float groundDisc=inward*inward-height*(2.0*R+height);
    bool ground=inward>0.0 && groundDisc>=0.0;
    float groundEnd=ground?start+height*(2.0*R+height)/max(0.00001,inward+sqrt(max(0.0,groundDisc))):1e8;
    float view=dot(normalize(entry),ray);
    float horizon=-sqrt(height*(2.0*R+height))/(R+height);
    float range=end-start;
    // Keep city scattering in the original path throughout the night and
    // preserve precision for short segments and rays tangent to the ground.
    float daylight=dot(normalize(entry),sun)-range/(R-1.0);
    float blend=smoothstep(0.025,0.065,daylight)*smoothstep(1.0,4.0,range);
    if(inward>0.0)blend*=smoothstep(0.0004,0.002,abs(view-horizon));
    if(groundEnd+0.02<end)blend=0.0;
    if(blend<1.0)AirAlongRay(eye,ray,limit,sun,transmission,radiance);
    if(blend<=0.0)return;

    float nu=clamp(dot(ray,sun),-1.0,1.0);
    vec4 r0,m0,r1=vec4(0.0),m1=vec4(0.0);
    sampleBoundary(entry,ray,sun,nu,ground,r0,m0);
    if(end<min(shell.y,groundEnd)-0.02)sampleBoundary(eye+ray*end,ray,sun,nu,ground,r1,m1);
    vec3 t=exp(-Rayleigh*max(0.0,r0.a-r1.a)-Aerosol*max(0.0,m0.a-m1.a));
    float phaseR=0.75*(1.0+nu*nu);
    const float g=0.73;
    float phaseM=0.90*(1.0-g*g)*pow(max(0.05,1.0+g*g-2.0*g*nu),-1.5);
    vec3 s=phaseR*max(vec3(0.0),r0.rgb-t*r1.rgb)+phaseM*max(vec3(0.0),m0.rgb-t*m1.rgb);
    transmission=mix(transmission,t,blend);
    radiance=mix(radiance,s,blend);
}

void fragment(){
    vec2 uv=gl_FragCoord.xy/u_airSize;
    float terrain;
    if(u_hasDepth){
        ivec2 size=textureSize(t_depth,0);
        ivec2 pixel=ivec2(uv*vec2(size));
        uvec4 bytes=uvec4(round(texelFetch(t_depth,pixel,0)*255.0));
        terrain=uintBitsToFloat(bytes.r|(bytes.g<<8u)|(bytes.b<<16u)|(bytes.a<<24u));
        uv=(vec2(pixel)+0.5)/vec2(size);
    }
    vec2 xy=uv*vec2(2.0,-2.0)+vec2(-1.0,1.0);
    vec3 ray=normalize(u_fwd+xy.x*u_right+xy.y*u_up);
    vec4 camera=cameraPose();
    if(!u_hasDepth)terrain=terrainDistance(camera.xyz,ray,hit(camera.xyz,ray,R+9.0),camera.w);
    vec3 transmission,radiance;
    lookupAir(camera.xyz,ray,terrain,u_sun,transmission,radiance);
    // Reserve a negative depth for sky. Positive values are logarithmic so
    // half floats retain useful precision from metres to the horizon.
    transmissionOut=vec4(transmission,terrain<1e7?log2(1.0+terrain):-1.0);
    radianceOut=vec4(radiance,1.0);
}
