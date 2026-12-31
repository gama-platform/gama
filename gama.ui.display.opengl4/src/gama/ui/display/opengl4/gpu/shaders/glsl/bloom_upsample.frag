#version 410 core

uniform sampler2D uSourceTex; // unit 0: coarser bloom mip level
uniform vec2 uTexelSize;      // 1.0 / source dimensions
uniform float uIntensity;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

void main() {
    // 8-tap Dual-Kawase tent filter (4 cardinal * 1 + 4 diagonal * 2) / 12.
    vec2 h = uTexelSize * 0.5;
    vec3 sum = vec3(0.0);
    sum += texture(uSourceTex, clamp(vUv + vec2(-h.x * 2.0, 0.0), 0.0, 1.0)).rgb;
    sum += texture(uSourceTex, clamp(vUv + vec2(-h.x,  h.y), 0.0, 1.0)).rgb * 2.0;
    sum += texture(uSourceTex, clamp(vUv + vec2(0.0,  h.y * 2.0), 0.0, 1.0)).rgb;
    sum += texture(uSourceTex, clamp(vUv + vec2( h.x,  h.y), 0.0, 1.0)).rgb * 2.0;
    sum += texture(uSourceTex, clamp(vUv + vec2( h.x * 2.0, 0.0), 0.0, 1.0)).rgb;
    sum += texture(uSourceTex, clamp(vUv + vec2( h.x, -h.y), 0.0, 1.0)).rgb * 2.0;
    sum += texture(uSourceTex, clamp(vUv + vec2(0.0, -h.y * 2.0), 0.0, 1.0)).rgb;
    sum += texture(uSourceTex, clamp(vUv + vec2(-h.x, -h.y), 0.0, 1.0)).rgb * 2.0;
    // Zero alpha preserves destination alpha during additive (GL_ONE, GL_ONE) blending.
    oColor = vec4((sum * (1.0 / 12.0)) * uIntensity, 0.0);
}
