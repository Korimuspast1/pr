#version 300 es
precision mediump float;
// Lambert + fresnel rim + animated scan-line highlight. With uUseTexture the
// baked albedo atlas replaces the voxel colour (viewer textured mode).
in vec3 vNormal;
in vec3 vWorldPos;
in vec3 vColor;
in vec2 vTexCoord;

uniform vec4 uColor;
uniform float uTime;
uniform int uMode;        // 0 = solid, 1 = wireframe
uniform int uUseTexture;  // 1 = sample uTexture with vTexCoord
uniform sampler2D uTexture;

out vec4 fragColor;

void main() {
    vec3 n = normalize(vNormal);
    vec3 lightDir = normalize(vec3(0.35, 0.9, 0.45));
    float diffuse = max(dot(n, lightDir), 0.0);
    float ambient = 0.42;

    // Fresnel rim: brighten grazing angles for that "x-ray scanner" look.
    vec3 viewDir = normalize(-vWorldPos);
    float fresnel = pow(1.0 - max(dot(n, viewDir), 0.0), 2.2);

    vec3 base = vColor;
    if (uUseTexture == 1) {
        vec4 baked = texture(uTexture, vTexCoord);
        base = baked.rgb * (baked.a > 0.5 ? 1.0 : 0.0) + vColor * (baked.a > 0.5 ? 0.0 : 1.0);
    }
    if (uMode == 1) {
        base = uColor.rgb;
    }

    // Horizontal scan sweep for live meshing feedback.
    float scan = smoothstep(0.92, 1.0, sin(vWorldPos.y * 12.0 - uTime * 3.0));
    vec3 color = base * (ambient + diffuse * 0.75) + fresnel * vec3(0.25, 0.85, 1.0) * 0.45;
    color += scan * 0.18;
    color *= uColor.rgb;

    float alpha = uColor.a;
    if (uMode == 1) alpha = 0.9;
    fragColor = vec4(color, alpha);
}
