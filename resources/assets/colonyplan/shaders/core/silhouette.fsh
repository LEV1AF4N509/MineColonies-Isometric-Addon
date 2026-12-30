#version 150
uniform sampler2D Sampler0;
in vec2 uv;
in vec4 tint;
out vec4 fragColor;
void main(){
    if(texture(Sampler0,uv).a>0.15) discard;
    vec2 px=1.6/vec2(textureSize(Sampler0,0));
    float edge=0.0;
    for(int x=-1;x<=1;x++) for(int y=-1;y<=1;y++)
        edge=max(edge,texture(Sampler0,uv+vec2(x,y)*px).a);
    if(edge<0.15) discard;
    fragColor=vec4(tint.rgb,tint.a*edge);
}
