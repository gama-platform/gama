#version 410 core

#include "common_ubo.glsl"

uniform sampler2D uSsaoTex;  // unit 0: raw or half-blurred GL_R8 ambient occlusion texture
uniform sampler2D uDepthTex; // unit 1: resolved depth texture (blur mode) or dummy texture (apply mode)

uniform int uMode;           // 0 = separable 9-tap bilateral blur, 1 = multiplicative apply onto resolvedFbo
uniform vec2 uDirection;     // (1/w, 0) for horizontal pass, (0, 1/h) for vertical pass
uniform mat4 uInvProj;
uniform float uRadius;
uniform float uAoIntensity;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

const float GAUSS_WEIGHTS[5] = float[5](0.227027, 0.1945946, 0.1216216, 0.054054, 0.016216);

float reconstructViewZ(vec2 uv, float depth) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 viewPos = uInvProj * ndc;
    float w = viewPos.w;
    return abs(w) > 1e-6 ? viewPos.z / w : -1e6;
}

void main() {
    if (uMode != 0) {
        float ao = texture(uSsaoTex, vUv).r;
        float factor = mix(1.0, ao, clamp(uAoIntensity, 0.0, 1.0));
        oColor = vec4(vec3(factor), 1.0);
        return;
    }

    float centerDepth = texture(uDepthTex, vUv).r;
    if (centerDepth >= 0.99999) {
        oColor = vec4(1.0, 0.0, 0.0, 1.0);
        return;
    }

    float centerZ = reconstructViewZ(vUv, centerDepth);
    // Scale depth sigma with view distance in perspective mode; use uRadius floor only for orthographic projections.
    float depthSigma = uProjection[3][3] > 0.5
        ? max(uRadius * 0.25, 1e-3)
        : max(abs(centerZ) * 0.03, 1e-3);

    float sum = texture(uSsaoTex, vUv).r * GAUSS_WEIGHTS[0];
    float weightSum = GAUSS_WEIGHTS[0];

    for (int i = -4; i <= 4; ++i) {
        if (i == 0) {
            continue;
        }
        vec2 sampleUv = clamp(vUv + uDirection * float(i), 0.0, 1.0);
        float sampleDepth = texture(uDepthTex, sampleUv).r;
        if (sampleDepth >= 0.99999) {
            continue;
        }
        float sampleZ = reconstructViewZ(sampleUv, sampleDepth);
        float dz = (sampleZ - centerZ) / depthSigma;
        float w = GAUSS_WEIGHTS[abs(i)] * exp(-dz * dz * 2.0);
        sum += texture(uSsaoTex, sampleUv).r * w;
        weightSum += w;
    }

    oColor = vec4(sum / max(weightSum, 1e-5), 0.0, 0.0, 1.0);
}
