#version 150
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Tile;
out vec2 uv;
out vec3 tint;
out vec3 pos;
out vec2 light;
void main(){
    gl_Position=ProjMat*ModelViewMat*vec4(Position,1.0);
    pos=Position+vec3(Tile.x,0.0,Tile.y);
    uv=UV0;
    tint=Color.rgb;
    float packedLight=floor(Color.a*255.0+0.5);
    light=vec2(floor(packedLight/16.0),mod(packedLight,16.0))/15.0;
}
