#version 150
uniform sampler2D Sampler0;
uniform sampler2D HeightMap;
uniform vec4 ColorModulator;
uniform vec4 Sun;
uniform vec4 Tile;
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
vec4 columnAt(ivec2 cell) {
    return round(texelFetch(HeightMap,cell & ivec2(511),0)*255.0);
}
float altitude(vec4 col){ return col.r+256.0*col.g-1024.0-col.b; }
float contour(vec4 here,vec4 next) {
    if(next.a==0.0)return 1.0;
    if((here.a==3.0)!=(next.a==3.0))return 1.0;
    if(here.a==3.0)return 0.0;
    return floor(altitude(here)/6.0)!=floor(altitude(next)/6.0)?0.24:0.0;
}
void main(){
    vec2 local=clamp(pos.xz-Tile.xy,vec2(0.001),vec2(15.999));
    int sides=int(Tile.w);
    float rim=16.0;
    if((sides&1)!=0)rim=min(rim,local.x);
    if((sides&2)!=0)rim=min(rim,16.0-local.x);
    if((sides&4)!=0)rim=min(rim,local.y);
    if((sides&8)!=0)rim=min(rim,16.0-local.y);
    ivec2 cell=ivec2(Tile.xy+local);
    vec4 col=columnAt(cell);
    float below=altitude(col)-pos.y;
    vec3 ink=vec3(.21,.125,.064);
    if(Tile.z>0.0){
        vec3 paint=col.a==1.0?vec3(.82,.78,.49):
                   col.a==2.0?vec3(.64,.69,.38):
                   col.a==3.0?vec3(.40,.64,.68):
                   col.a==4.0?vec3(.93,.81,.56):
                   col.a==5.0?vec3(.94,.9,.79):vec3(.79,.62,.44);
        float line=max(contour(col,columnAt(cell+ivec2(1,0))),contour(col,columnAt(cell+ivec2(0,1))));
        vec3 normal=normalize(cross(dFdx(pos),dFdy(pos)));
        float relief=dot(normal*sign(normal.y),normalize(vec3(-.6,.9,-.35)));
        float grain=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.00584))));
        paint*=.86+.17*relief+.065*grain;
        paint=mix(paint,ink,max(.65*line,1.0-smoothstep(.22,.96,rim)));
        fragColor=vec4(paint*mix(vec3(.48,.52,.62),vec3(1),Sun.z),.94)*ColorModulator;
        return;
    }
    if(below>1.25+smoothstep(2.0,12.0,rim)*44.0)discard;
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
    vec3 base=texel.rgb*tint;
    vec3 color=base*lit;
    float depth=smoothstep(.15,3.8,below)*(1.0-smoothstep(0.0,6.0,rim));
    color=mix(color,ink*.48,max(depth,.68*(1.0-smoothstep(0.0,5.0,rim))));
    if(rim<.24)color=ink*.6;
    fragColor=vec4(color,col.a==3.0?1.0:texel.a)*ColorModulator;
}
