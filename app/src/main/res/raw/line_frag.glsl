#version 300 es
precision mediump float;
in float vHeight;
uniform vec4 uColor;
uniform int uMode;  // 0 = scan-volume cage fade, 1 = flat overlay line
out vec4 fragColor;
void main() {
    // Holographic cage: denser at the bottom, fading towards the top.
    // uMode 1 keeps the alpha constant for measurement / grid lines, which do
    // not live in a unit-height box.
    float fade = uMode == 1 ? 1.0 : mix(1.0, 0.35, clamp(vHeight, 0.0, 1.0));
    fragColor = vec4(uColor.rgb, uColor.a * fade);
}
