#version 410 core

#include "common_ubo.glsl"

uniform sampler2D uDepthTex;  // unit 0: resolved non-MSAA GL_DEPTH24_STENCIL8 texture
uniform sampler2D uNormalTex; // unit 1: resolved view-space normal texture (RGB10_A2, encoded *0.5+0.5)
uniform sampler2D uNoiseTex;  // unit 2: 4x4 tiled RG16F rotation vector noise texture

uniform mat4 uInvProj;
uniform vec2 uSsaoSize;
uniform float uRadius;
uniform vec3 uSamples[16];

in vec2 vUv;
layout(location = 0) out vec4 oAo;

vec3 reconstructViewPos(vec2 uv, float depth) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 viewPos = uInvProj * ndc;
    float w = viewPos.w;
    return abs(w) > 1e-6 ? viewPos.xyz / w : vec3(0.0, 0.0, -1e6);
}

void main() {
    float depth = texture(uDepthTex, vUv).r;
    if (depth >= 0.99999) {
        oAo = vec4(1.0);
        return;
    }

    vec3 rawN = texture(uNormalTex, vUv).rgb * 2.0 - 1.0;
    float nLenSq = dot(rawN, rawN);
    if (nLenSq < 1e-6) {
        oAo = vec4(1.0);
        return;
    }
    vec3 normal = rawN * inversesqrt(nLenSq);
    vec3 fragPos = reconstructViewPos(vUv, depth);

    vec2 noise = texture(uNoiseTex, vUv * (uSsaoSize * 0.25)).rg;
    vec3 randomVec = vec3(noise, 0.0);
    vec3 tangent = randomVec - normal * dot(randomVec, normal);
    float tLenSq = dot(tangent, tangent);
    if (tLenSq < 1e-6) {
        vec3 fallback = abs(normal.z) < 0.99 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
        tangent = cross(fallback, normal);
        tLenSq = dot(tangent, tangent);
    }
    tangent *= inversesqrt(max(tLenSq, 1e-12));
    vec3 bitangent = cross(normal, tangent);
    mat3 tbn = mat3(tangent, bitangent, normal);

    // Adapt sample radius to view-space depth in perspective mode so crevices and urban canyons occlude clearly
    // across 10..10,000-unit worlds.
    float maxEnv = max(uWorldDims.z, 1.0);
    float radius = isOrtho() ? max(uRadius * 2.5, 0.15)
        : clamp(abs(fragPos.z) * 0.06, max(maxEnv * 0.006, 0.15), max(maxEnv * 0.11, 1.5));
    float bias = radius * 0.02;

    float occlusion = 0.0;
    for (int i = 0; i < 16; ++i) {
        vec3 samplePos = fragPos + (tbn * uSamples[i]) * radius;
        vec4 offset = uProjection * vec4(samplePos, 1.0);
        if (offset.w <= 1e-5) {
            continue;
        }
        vec2 sampleUv = (offset.xy / offset.w) * 0.5 + 0.5;
        if (sampleUv.x < 0.0 || sampleUv.x > 1.0 || sampleUv.y < 0.0 || sampleUv.y > 1.0) {
            continue;
        }
        float sampleDepthBuf = texture(uDepthTex, sampleUv).r;
        if (sampleDepthBuf >= 0.99999) {
            continue;
        }
        // In right-handed OpenGL view space, closer surfaces have larger (less negative) Z.
        float sceneZ = reconstructViewPos(sampleUv, sampleDepthBuf).z;
        float rangeCheck = smoothstep(0.0, 1.0, radius / max(abs(fragPos.z - sceneZ), 1e-4));
        occlusion += (sceneZ >= samplePos.z + bias ? 1.0 : 0.0) * rangeCheck;
    }

    float ao = clamp(1.0 - occlusion * (1.05 / 16.0), 0.08, 1.0);
    ao = pow(ao, 1.25);
    oAo = vec4(ao, 0.0, 0.0, 1.0);
}
