#version 300 es
// Radar point-sprite vertex shader (Module A.2).
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aColor;

uniform mat4 uViewProjection;
uniform vec3 uCamera;
uniform float uPointSize;
uniform float uTime;

out vec3 vColor;
out float vHeight;
out float vDistance;

void main() {
    gl_Position = uViewProjection * vec4(aPosition, 1.0);

    // Perspective-correct point size: closer points get slightly larger.
    float dist = length(aPosition - uCamera);
    gl_PointSize = clamp(uPointSize * (1.2 / max(dist, 0.35)), 1.0, 24.0);

    // Scan-line sweep: points briefly brighten as the sweep passes them.
    float sweep = 0.5 + 0.5 * sin(uTime * 2.0 + aPosition.y * 8.0);
    vColor = mix(aColor, vec3(1.0), sweep * 0.35);
    vHeight = aPosition.y;
    vDistance = dist;
}
