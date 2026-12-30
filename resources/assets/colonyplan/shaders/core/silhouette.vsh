#version 150
uniform mat4 ProjMat;
uniform mat4 ModelViewMat;
in vec3 Position;
in vec2 UV0;
in vec4 Color;
out vec2 uv;
out vec4 tint;
void main(){
    gl_Position=ProjMat*ModelViewMat*vec4(Position,1.0);
    tint=Color;
    uv=UV0;
}
