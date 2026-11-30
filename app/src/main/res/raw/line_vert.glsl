#version 300 es
// Line / wireframe / measurement-overlay vertex shader.
layout(location = 0) in vec3 aPosition;
uniform mat4 uViewProjection;
uniform mat4 uModel;
out float vHeight;
void main() {
    vec4 world = uModel * vec4(aPosition, 1.0);
    // 0 at the bottom of the unit cube, 1 at the top (cage fade in line_frag).
    vHeight = aPosition.y + 0.5;
    gl_Position = uViewProjection * world;
}
