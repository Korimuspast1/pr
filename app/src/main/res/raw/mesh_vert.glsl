#version 300 es
// Mesh vertex shader shared by the live scan overlay and the model viewer.
// Vertex colours come from the TSDF voxel accumulation; UVs come from the baked
// texture atlas (viewer only; the live overlay supplies no UVs).
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec3 aColor;
layout(location = 3) in vec2 aTexCoord;

uniform mat4 uViewProjection;
uniform mat4 uModel;
uniform float uTime;

out vec3 vNormal;
out vec3 vWorldPos;
out vec3 vColor;
out vec2 vTexCoord;

void main() {
    vec4 world = uModel * vec4(aPosition, 1.0);
    vWorldPos = world.xyz;
    vNormal = normalize(mat3(uModel) * aNormal);
    vColor = aColor;
    vTexCoord = aTexCoord;
    gl_Position = uViewProjection * world;
}
