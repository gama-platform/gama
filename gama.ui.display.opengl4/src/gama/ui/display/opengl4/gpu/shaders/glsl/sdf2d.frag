#version 410 core

#include "common_ubo.glsl"
#include "lighting.glsl"

const uint SDF_FLAG_FILLED   = 1u << 24u;
const uint SDF_FLAG_BORDER   = 1u << 25u;
const uint SDF_FLAG_HALO     = 1u << 26u;
const uint SDF_FLAG_SELECTED = 1u << 27u;
const uint SDF_FLAG_LIT      = 1u << 28u;
const uint SDF_FLAG_CIRCLE   = 1u << 29u;

in vec2 vLocalPos;
in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vViewNormal;
flat in vec2 vHalfSize;
flat in float vCornerRadius;
flat in float vBorderWidthPx;
flat in float vHaloWidthPx;
flat in vec4 vFillColor;
flat in vec4 vBorderColor;
flat in vec4 vHaloColor;
flat in uint vFlags;

#ifdef WBOIT
layout(location = 0) out vec4 oAccum;
layout(location = 1) out float oReveal;
#else
layout(location = 0) out vec4 oColor;
layout(location = 1) out vec4 oNormal;
layout(location = 2) out vec4 oHaloMask;
#endif

void main() {
    float d;
    bool isEllipse = (vCornerRadius < 0.0) || ((vFlags & SDF_FLAG_CIRCLE) != 0u);
    if (isEllipse) {
        vec2 ab = max(vHalfSize, vec2(1e-6));
        if (abs(ab.x - ab.y) <= 1e-5 * max(ab.x, ab.y)) {
            d = length(vLocalPos) - ab.x;
        } else {
            // Gradient-normalized ellipse SDF (exact near boundary, NaN-free at origin).
            vec2 pa = vLocalPos / ab;
            float k0 = length(pa);
            if (k0 < 1e-6) {
                d = -min(ab.x, ab.y);
            } else {
                float k1 = length(pa / ab);
                d = k0 * (k0 - 1.0) / max(k1, 1e-6);
            }
        }
    } else {
        float r = clamp(vCornerRadius, 0.0, min(vHalfSize.x, vHalfSize.y));
        vec2 q = abs(vLocalPos) - (vHalfSize - vec2(r));
        d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }

    // Evaluate isotropic Euclidean gradient norm in uniform control flow prior to any discard.
    float pxSize = max(length(vec2(dFdx(d), dFdy(d))), 1e-6);
    float halfPx = 0.5 * pxSize;

    bool hasFill = ((vFlags & SDF_FLAG_FILLED) != 0u) && (vFillColor.a > 0.0);
    bool hasBorder = ((vFlags & SDF_FLAG_BORDER) != 0u) && (vBorderColor.a > 0.0) && (vBorderWidthPx > 0.0);

    float fillCov = hasFill ? (1.0 - smoothstep(-halfPx, halfPx, d)) : 0.0;
    float halfBorder = 0.5 * vBorderWidthPx * pxSize;
    float borderCov = hasBorder ? (1.0 - smoothstep(-halfPx, halfPx, abs(d) - halfBorder)) : 0.0;

    float fa = vFillColor.a * fillCov;
    float ba = vBorderColor.a * borderCov;
    float outA = ba + fa * (1.0 - ba);

    // Multiply layer opacity (layerAlpha * sliceFadeAlpha) strictly once per fragment.
    // Discard near-zero AA fringe fragments (<= 0.02) so non-blended MRT normal/halo outputs and depth stay clean.
    float finalAlpha = outA * uLayerParams.x;
    if (finalAlpha <= 0.02) {
        discard;
    }

    vec3 outRgb = (vBorderColor.rgb * ba + vFillColor.rgb * fa * (1.0 - ba)) / max(outA, 1e-6);
    if (((vFlags & SDF_FLAG_LIT) != 0u) && isLightingOn()) {
        outRgb = computeFragmentLighting(outRgb, vWorldPos, vWorldNormal, gl_FrontFacing);
    }

#ifdef WBOIT
    float wboitAlpha = clamp(finalAlpha, 0.0, 1.0);
    float wboitWeight = computeWboitWeight(wboitAlpha, gl_FragCoord.z, gl_FragCoord.w);
    oAccum = vec4(outRgb * wboitAlpha, wboitAlpha) * wboitWeight;
    oReveal = wboitAlpha;
#else
    oColor = vec4(outRgb, finalAlpha);

    float vnLenSq = dot(vViewNormal, vViewNormal);
    vec3 viewN = vnLenSq > 1e-12 ? vViewNormal * inversesqrt(vnLenSq) : vec3(0.0, 0.0, 1.0);
    if (!gl_FrontFacing) {
        viewN = -viewN;
    }
    oNormal = vec4(viewN * 0.5 + 0.5, 1.0);

    if (((vFlags & SDF_FLAG_HALO) != 0u) && vHaloWidthPx > 0.0) {
        oHaloMask = vec4(vHaloColor.rgb, clamp(vHaloWidthPx / 32.0, 0.0, 1.0));
    } else if ((vFlags & SDF_FLAG_SELECTED) != 0u) {
        vec3 selRgb = vHaloColor.a > 0.0 ? vHaloColor.rgb : vec3(1.0, 0.85, 0.2);
        oHaloMask = vec4(selRgb, 4.0 / 32.0);
    } else {
        oHaloMask = vec4(0.0);
    }
#endif
}
