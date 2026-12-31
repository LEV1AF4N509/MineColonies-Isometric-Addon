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
        vec4 code=texelFetch(HeightMap,cell & ivec2(511),0);
        if(code.a>.49 || code.a==0.0)break;
        float h=dot(round(code.rg*255.0),vec2(1.0,256.0))-1024.0;
        float gap=h-pos.y-(start+float(k))*slope;
        depth=max(depth,smoothstep(-.05,.45+.085*float(k),gap));
        if(depth>0.99) break;
    }
    return depth;
}
vec4 columnAt(ivec2 cell) {
    vec4 data=round(texelFetch(HeightMap,cell & ivec2(511),0)*255.0);
    data.a=mod(data.a,128.0);
    return data;
}
float altitude(vec4 col){ return col.r+256.0*col.g-1024.0-col.b; }
float contour(vec4 here,vec4 next) {
    if(next.a==0.0)return 1.0;
    if((here.a==3.0)!=(next.a==3.0))return 1.0;
    if(here.a==3.0)return 0.0;
    return floor(altitude(here)/6.0)!=floor(altitude(next)/6.0)?0.24:0.0;
}
void main(){
    if(Tile.z<0.0){
        fragColor=vec4(mix(vec3(.06,.055,.058),vec3(.20,.15,.105),Sun.z),1.0);
        return;
    }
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
    vec3 paint=col.a==1.0?vec3(.82,.78,.49):
                   col.a==2.0?vec3(.64,.69,.38):
                   col.a==3.0?vec3(.40,.64,.68):
                   col.a==4.0?vec3(.93,.81,.56):
                   col.a==5.0?vec3(.94,.9,.79):vec3(.79,.62,.44);
    if(Tile.z>0.0){
        float line=max(contour(col,columnAt(cell+ivec2(1,0))),contour(col,columnAt(cell+ivec2(0,1))));
        vec3 normal=normalize(cross(dFdx(pos),dFdy(pos)));
        float relief=dot(normal*sign(normal.y),normalize(vec3(-.6,.9,-.35)));
        float grain=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.00584))));
        paint*=.86+.17*relief+.065*grain;
        paint=mix(paint,ink,max(.65*line,1.0-smoothstep(.22,.96,rim)));
        paint=mix(paint,vec3(.85,.72,.49),.30);
        fragColor=vec4(paint*mix(vec3(.65,.62,.58),vec3(1),Sun.z),.94)*ColorModulator;
        return;
    }
    if(below>1.25+smoothstep(2.0,12.0,rim)*44.0)discard;
    vec4 texel=texture(Sampler0,uv);
    // At night fill gaps in leaf textures with shaded foliage, so single
    // pixels of birch bark or parchment don't sparkle through distant crowns.
    bool canopy=(sides&4096)!=0;
    if(canopy){
        if(texel.a<.45 && Sun.z>.75)discard;
        texel.rgb=mix(vec3(.24),texel.rgb,smoothstep(.15,.80,texel.a));
    }else if(texel.a<.1)discard;
    vec3 sky=mix(vec3(.26,.34,.51),vec3(1.0,.99,.97),Sun.z);
    sky*=mix(vec3(1.0),vec3(1.12,.87,.71),Sun.w);
    sky*=.28+.72*pow(light.x,1.35);
    float visibility=1.0-.38*Sun.z*shadow();
    sky*=mix(vec3(.82,.88,1.0)*visibility,vec3(1.0),visibility*visibility);
    float glow=light.y*light.y*(.7+.3*light.y);
    vec3 lamp=glow*mix(vec3(1.46,.90,.44),vec3(1.23,1.08,.87),smoothstep(.76,1.0,light.y));
    vec3 lit=sky+lamp*max(vec3(.06),1.0-sky*.90);
    lit=min(lit,vec3(1.24,1.16,1.05));
    vec3 base=texel.rgb*tint;
    vec3 color=base*lit;
    float depth=smoothstep(.15,3.8,below)*(1.0-smoothstep(0.0,6.0,rim));
    float seam=16.0;
    if(sides>=16){
        vec2 farSide=16.0-local;
        if((sides&16)!=0)seam=min(seam,local.x);
        if((sides&32)!=0)seam=min(seam,farSide.x);
        if((sides&64)!=0)seam=min(seam,local.y);
        if((sides&128)!=0)seam=min(seam,farSide.y);
        if((sides&256)!=0)seam=min(seam,length(local));
        if((sides&512)!=0)seam=min(seam,length(vec2(farSide.x,local.y)));
        if((sides&1024)!=0)seam=min(seam,length(vec2(local.x,farSide.y)));
        if((sides&2048)!=0)seam=min(seam,length(farSide));
    }
    float outer=smoothstep(0.0,2.0,seam-rim);
    color=mix(color,ink*.48,max(depth,outer*.68*(1.0-smoothstep(0.0,5.0,rim))));
    if(rim<.24)color=mix(color,ink*.6,outer);
    if(seam<11.0){
        float feather=1.0-smoothstep(0.0,9.0,seam*(1.0+.08*sin(pos.x*1.57)+.08*sin(pos.z*1.57)));
        paint=mix(paint*1.03,vec3(.85,.72,.49),.30)*mix(vec3(.65,.62,.58),vec3(1),Sun.z);
        color=mix(color,paint,feather*(col.a==3.0?1.0:.88)*(1.0-smoothstep(.7,3.8,below)));
    }
    fragColor=vec4(color,canopy || col.a==3.0?1.0:texel.a)*ColorModulator;
}
