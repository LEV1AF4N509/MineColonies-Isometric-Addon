#version 150
uniform sampler2D Sampler0;
uniform sampler2D HeightMap;
uniform vec4 ColorModulator;
uniform vec4 Sun;
in vec2 uv;
in vec3 tint;
in vec3 pos;
in vec2 light;
out vec4 fragColor;

// Trace toward the sun along Minecraft's east-west axis. The first step
// reaches the edge of this column, so the shadow moves within a block.
float shadow(){
    if(Sun.z<0.01 || abs(Sun.x)<0.012) return 0.0;
    float dir=sign(Sun.x);
    float slope=max(0.06,Sun.y/abs(Sun.x));
    float start=dir>0.0?1.0-fract(pos.x):fract(pos.x);
    ivec2 cell=ivec2(floor(pos.xz));
    float depth=0.0;
    for(int k=0;k<24;k++){
        cell.x+=int(dir);
        vec2 code=texelFetch(HeightMap,cell & ivec2(511),0).rg;
        float h=dot(round(code*255.0),vec2(1.0,256.0))-1024.0;
        float gap=h-pos.y-(start+float(k))*slope;
        depth=max(depth,smoothstep(0.0,0.28+0.035*float(k),gap));
        if(depth>0.99) break;
    }
    return depth;
}
void main(){
    vec4 texel=texture(Sampler0,uv);
    if(texel.a<0.1) discard;
    vec3 sky=mix(vec3(0.23,0.30,0.49),vec3(1.0),Sun.z);
    sky*=mix(vec3(1.0),vec3(1.09,0.85,0.69),Sun.w);
    sky*=0.48+0.52*light.x;
    sky*=1.0-0.39*Sun.z*shadow();
    float glow=pow(light.y,1.55);
    vec3 lamp=glow*vec3(1.22,0.96,0.65);
    vec3 lit=sky+lamp*max(vec3(0.0),1.0-sky*0.9);
    lit=mix(lit,vec3(1.1,1.04,0.94),smoothstep(0.92,1.0,light.y)*0.78);
    fragColor=vec4(texel.rgb*tint*lit,texel.a)*ColorModulator;
}
