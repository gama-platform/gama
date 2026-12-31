#version 410 core

#include "common_ubo.glsl"

uniform sampler2D uSdfAtlas;   // unit 0: GL_R8 signed-distance glyph atlas (0.5 = edge, >0.5 inside)
uniform sampler2D uSceneColor; // unit 1: resolved scene color snapshot for #adaptive luminance contrast

const uint TEXT_FLAG_ADAPTIVE = 1u << 25u;
const uint TEXT_FLAG_HAS_HALO = 1u << 27u;

in vec2 vUv;
flat in vec4 vColor;
flat in vec4 vHaloColor;
flat in float vHaloWidthPx;
flat in uint vFlags;

layout(location = 0) out vec4 oColor;
layout(location = 1) out vec4 oNormal;
layout(location = 2) out vec4 oHaloMask;

void main() {
    // Evaluate SDF sample and analytic screen-space derivative in uniform control flow before any discard.
    float sdf = texture(uSdfAtlas, vUv).r;
    float sdfGrad = max(length(vec2(dFdx(sdf), dFdy(sdf))), 0.01);
    float aa = clamp(0.5 * sdfGrad, 0.005, 0.45);
    float fillCov = smoothstep(0.5 - aa, 0.5 + aa, sdf);

    bool hasHalo = ((vFlags & TEXT_FLAG_HAS_HALO) != 0u) && (vHaloWidthPx > 0.0) && (vHaloColor.a > 0.0);
    float haloCov = 0.0;
    if (hasHalo) {
        float haloEdge = clamp(0.5 - vHaloWidthPx * sdfGrad, aa, 0.5);
        haloCov = smoothstep(max(0.0, haloEdge - aa), min(1.0, haloEdge + aa), sdf);
    }

    vec4 fgColor = vColor;
    if ((vFlags & TEXT_FLAG_ADAPTIVE) != 0u) {
        vec2 vp = max(uViewportDpi.xy, vec2(1.0));
        vec2 uv = gl_FragCoord.xy / vp;
        vec2 texel = 1.0 / vp;
        vec3 c0 = textureLod(uSceneColor, clamp(uv, 0.0, 1.0), 0.0).rgb;
        vec3 c1 = textureLod(uSceneColor, clamp(uv + vec2(-2.0, -2.0) * texel, 0.0, 1.0), 0.0).rgb;
        vec3 c2 = textureLod(uSceneColor, clamp(uv + vec2( 2.0, -2.0) * texel, 0.0, 1.0), 0.0).rgb;
        vec3 c3 = textureLod(uSceneColor, clamp(uv + vec2(-2.0,  2.0) * texel, 0.0, 1.0), 0.0).rgb;
        vec3 c4 = textureLod(uSceneColor, clamp(uv + vec2( 2.0,  2.0) * texel, 0.0, 1.0), 0.0).rgb;
        vec3 bg = (c0 + c1 + c2 + c3 + c4) * 0.2;
        float lum = 0.2126 * bg.r + 0.7152 * bg.g + 0.0722 * bg.b;
        fgColor = vec4(lum > 0.35 ? vec3(0.0) : vec3(1.0), fgColor.a);
    }

    float fa = fgColor.a * fillCov;
    float ha = hasHalo ? vHaloColor.a * haloCov : 0.0;
    float outA = fa + ha * (1.0 - fa);

    // Multiply layer opacity (layerAlpha * sliceFadeAlpha) strictly once per fragment.
    float finalAlpha = outA * uLayerParams.x;
    if (finalAlpha <= 0.02) {
        discard;
    }

    vec3 outRgb = outA > 1e-6 ? (fgColor.rgb * fa + vHaloColor.rgb * ha * (1.0 - fa)) / outA : fgColor.rgb;
    oColor = vec4(outRgb, finalAlpha);
    oNormal = vec4(0.5, 0.5, 1.0, 1.0);
    // SDF halo is already composited into oColor; keep oHaloMask zeroed to avoid double-haloing in the JFA pass.
    oHaloMask = vec4(0.0);
}
