shader_type canvas_item;
render_mode unshaded, blend_disabled;
#include "res://earth_common.gdshaderinc"

void fragment(){
    // March the ray through the same terrain pixel used for its depth.
    vec2 size=vec2(textureSize(t_depth,0));
    vec2 uv=(floor(UV*size)+0.5)/size;
    vec2 xy=uv*vec2(2.0,-2.0)+vec2(-1.0,1.0);
    vec3 ray=normalize(u_fwd+xy.x*u_right+xy.y*u_up);
    float weight=1.0-smoothstep(160.0,210.0,length(u_eye)-R);
    vec4 layer=volume(cameraPose().xyz,ray,u_sun,cachedDistance(uv),weight,FRAGCOORD.xy);
    COLOR=vec4(layer.rgb*layer.a,layer.a);
}
