#version 410 core

uniform sampler2D uSceneColor;
uniform sampler2D uSsaoTex;
uniform sampler2D uWboitAccum;
uniform sampler2D uWboitReveal;
uniform sampler2D uHaloTex;
uniform sampler2D uBloomTex;

uniform int uUseSsao;
uniform float uAoIntensity;
uniform int uUseWboit;
uniform int uUseHalo;
uniform int uUseBloom;
uniform float uBloomIntensity;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

void main() {
    vec3 color = texture(uSceneColor, vUv).rgb;

    if (uUseSsao != 0) {
        float ssao = texture(uSsaoTex, vUv).r;
        color *= mix(1.0, ssao, clamp(uAoIntensity, 0.0, 1.0));
    }

    if (uUseWboit != 0) {
        vec4 accum = texture(uWboitAccum, vUv);
        float reveal = clamp(texture(uWboitReveal, vUv).r, 0.0, 1.0);
        vec3 avg = accum.rgb / max(accum.a, 1e-5);
        color = mix(avg, color, reveal);
    }

    if (uUseHalo != 0) {
        vec4 halo = texture(uHaloTex, vUv);
        color = mix(color, halo.rgb, clamp(halo.a, 0.0, 1.0));
    }

    if (uUseBloom != 0) {
        vec3 bloom = texture(uBloomTex, vUv).rgb;
        color += bloom * uBloomIntensity;
    }

    oColor = vec4(color, 1.0);
}
