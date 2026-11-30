#version 300 es
precision mediump float;
// Soft gaussian point sprite; distance / height drive the red->cyan->white
// "unmapped / locked / high confidence" gradient.
in vec3 vColor;
in float vHeight;
in float vDistance;

uniform float uTime;

out vec4 fragColor;

void main() {
    vec2 uv = gl_PointCoord * 2.0 - 1.0;
    float r2 = dot(uv, uv);
    if (r2 > 1.0) discard;
    float glow = exp(-r2 * 3.2);

    // Red = too close / unmapped, cyan = locked surface, white = precise hit.
    float t = clamp((vDistance - 0.4) / 2.2, 0.0, 1.0);
    vec3 radar = mix(vec3(1.0, 0.18, 0.12), vec3(0.2, 0.95, 1.0), smoothstep(0.0, 0.35, t));
    radar = mix(radar, vec3(0.85, 1.0, 1.0), 1.0 - smoothstep(0.35, 0.75, t));
    vec3 color = mix(vColor, radar, 0.65);

    fragColor = vec4(color * glow, glow * 0.85);
}
