shader_type canvas_item;
render_mode unshaded, blend_disabled;
#include "res://earth_common.gdshaderinc"

void fragment(){
    vec2 xy=vec2(UV.x*2.0-1.0,1.0-UV.y*2.0);
    vec3 ray=normalize(u_fwd+xy.x*u_right+xy.y*u_up);
    vec4 camera=cameraPose();
    float distanceKm=terrainDistance(camera.xyz,ray,hit(camera.xyz,ray,R+9.0),camera.w);
    uint bits=floatBitsToUint(distanceKm);
    COLOR=vec4(float(bits&255u),float((bits>>8u)&255u),
               float((bits>>16u)&255u),float(bits>>24u))/255.0;
}
