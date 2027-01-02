#version 410 core

#include "common_ubo.glsl"

const uint POLY_CAP_ROUND   = 0u;
const uint POLY_CAP_FLAT    = 1u;
const uint POLY_CAP_SQUARE  = 2u;
const uint POLY_JOIN_ROUND  = 0u;
const uint POLY_STYLE_DASHED = 1u;
const uint POLY_STYLE_DOTTED = 2u;

noperspective in vec2 vLocalPos;
in float vDistWorld;
flat in vec4 vColor;
flat in vec4 vSegParams;  // (segLenPx, halfWidthPx, pxPerWorld, 0.0)
flat in vec4 vJoinA;      // (joinNormalA.xy, bevelOutLocalA.xy)
flat in vec4 vJoinB;      // (joinNormalB.xy, bevelOutLocalB.xy)
flat in vec4 vJoinParams; // (bevelDistA, bevelDistB, useBevelA, useBevelB)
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
    float segLen = vSegParams.x;
    float halfW = vSegParams.y;
    float pxPerWorld = vSegParams.z;

    uint cap = vFlags & 0x3u;
    uint join = (vFlags >> 2u) & 0x3u;
    uint style = (vFlags >> 4u) & 0x3u;
    bool hasPrev = (vFlags & 0x40u) != 0u;
    bool hasNext = (vFlags & 0x80u) != 0u;

    float x = vLocalPos.x;
    float y = vLocalPos.y;
    float sdf = abs(y) - halfW;

    float dxStart = max(-x, 0.0);
    float dxEnd = max(x - segLen, 0.0);
    float effectiveAlpha = vColor.a * uLayerParams.x;
    // Small overlap bias on opaque miter/bevel bisectors prevents 0.5-over-0.5 hairline seams across wide joints.
    float seamBias = effectiveAlpha >= 0.999 ? 0.5 : 0.0;

    if (!hasPrev) {
        if (cap == POLY_CAP_ROUND) {
            sdf = max(sdf, length(vec2(dxStart, y)) - halfW);
        } else if (cap == POLY_CAP_FLAT) {
            sdf = max(sdf, -x);
        } else if (cap == POLY_CAP_SQUARE) {
            sdf = max(sdf, -x - halfW);
        }
    } else if (join == POLY_JOIN_ROUND) {
        sdf = max(sdf, length(vec2(dxStart, y)) - halfW);
        // Clip translucent round joins at the join bisector half-plane to avoid dark double-blended overlap disks.
        if (effectiveAlpha < 0.999) {
            sdf = max(sdf, -dot(vLocalPos, vJoinA.xy));
        }
    } else {
        float dBisA = -dot(vLocalPos, vJoinA.xy) - seamBias;
        sdf = max(sdf, dBisA);
        if (vJoinParams.z > 0.5) {
            float dBevelA = dot(vLocalPos, vJoinA.zw) - vJoinParams.x;
            sdf = max(sdf, dBevelA);
        }
    }

    if (!hasNext) {
        if (cap == POLY_CAP_ROUND) {
            sdf = max(sdf, length(vec2(dxEnd, y)) - halfW);
        } else if (cap == POLY_CAP_FLAT) {
            sdf = max(sdf, x - segLen);
        } else if (cap == POLY_CAP_SQUARE) {
            sdf = max(sdf, x - segLen - halfW);
        }
    } else if (join == POLY_JOIN_ROUND) {
        sdf = max(sdf, length(vec2(dxEnd, y)) - halfW);
        if (effectiveAlpha < 0.999) {
            vec2 relB = vec2(x - segLen, y);
            sdf = max(sdf, -dot(relB, vJoinB.xy));
        }
    } else {
        vec2 relB = vec2(x - segLen, y);
        float dBisB = -dot(relB, vJoinB.xy) - seamBias;
        sdf = max(sdf, dBisB);
        if (vJoinParams.w > 0.5) {
            float dBevelB = dot(relB, vJoinB.zw) - vJoinParams.y;
            sdf = max(sdf, dBevelB);
        }
    }

    // Evaluate isotropic Euclidean screen-space gradient before any discard so line thickness and AA feather width
    // stay invariant across all orientations (avoiding fwidth's 41% L1 diagonal widening and shallow-angle beading).
    vec2 gradSdf = vec2(dFdx(sdf), dFdy(sdf));
    float aa = max(0.75, length(gradSdf) * 0.75);
    float coverage = 1.0 - smoothstep(-aa, aa, sdf);

    if (style == POLY_STYLE_DASHED) {
        float distPx = vDistWorld * pxPerWorld;
        float period = max(halfW * 10.0, 12.0);
        float dashLen = period * 0.6;
        float distDeriv = max(length(vec2(dFdx(distPx), dFdy(distPx))), 1.0);
        float dashAa = distDeriv * 0.75;
        float m = mod(distPx, period);
        float dDash = (m <= dashLen) ? -min(m, dashLen - m) : min(m - dashLen, period - m);
        float dashCov = 1.0 - smoothstep(-dashAa, dashAa, dDash);
        // Band-limit heavily foreshortened or distant dashes toward their duty-cycle mean to prevent moire sparkling.
        float bandFade = smoothstep(period * 0.22, period * 0.48, distDeriv);
        coverage *= mix(dashCov, 0.6, bandFade);
    } else if (style == POLY_STYLE_DOTTED) {
        float distPx = vDistWorld * pxPerWorld;
        float period = max(halfW * 5.0, 6.0);
        float distDeriv = max(length(vec2(dFdx(distPx), dFdy(distPx))), 1.0);
        float dotAa = max(aa, distDeriv * 0.75);
        float m = mod(distPx, period) - period * 0.5;
        float dotSdf = length(vec2(m, y)) - halfW;
        float dotCov = 1.0 - smoothstep(-dotAa, dotAa, dotSdf);
        float bandFade = smoothstep(period * 0.22, period * 0.48, distDeriv);
        coverage = min(coverage, mix(dotCov, 0.45, bandFade));
    }

    // Multiply layer opacity (layerAlpha * sliceFadeAlpha) strictly once per fragment.
    float alpha = effectiveAlpha * coverage;
    if (coverage <= 0.003 || alpha <= 0.003) {
        discard;
    }

#ifdef WBOIT
    float wboitAlpha = clamp(alpha, 0.0, 1.0);
    float wboitWeight = computeWboitWeight(wboitAlpha, gl_FragCoord.z, gl_FragCoord.w);
    oAccum = vec4(vColor.rgb * wboitAlpha, wboitAlpha) * wboitWeight;
    oReveal = wboitAlpha;
#else
    oColor = vec4(vColor.rgb, alpha);
    oNormal = vec4(0.5, 0.5, 1.0, 1.0);
    oHaloMask = vec4(0.0);
#endif
}
