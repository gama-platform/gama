#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec3 aPrev;
layout(location = 1) in vec3 aPosA;
layout(location = 2) in vec3 aPosB;
layout(location = 3) in vec3 aNext;
layout(location = 4) in uvec4 aMeta; // (.x = rgba8, .y = floatBits(widthPx), .z = floatBits(distA), .w = flags|pickId)

uniform mat4 uPickViewProj;
uniform float uPickProj11;

const float W_CLIP = 1e-4;
const float AA_PAD = 1.5;
const float MITER_LIMIT_RATIO = 4.0;
const float MIN_MITER_COS = 1.0 / MITER_LIMIT_RATIO;

const uint POLY_CAP_ROUND   = 0u;
const uint POLY_CAP_FLAT    = 1u;
const uint POLY_CAP_SQUARE  = 2u;
const uint POLY_JOIN_ROUND  = 0u;
const uint POLY_JOIN_MITER  = 1u;
const uint POLY_FLAG_HAS_PREV = 1u << 30u;
const uint POLY_FLAG_HAS_NEXT = 1u << 31u;

const vec2 QUAD_CORNERS[6] = vec2[6](
    vec2(0.0, -1.0),
    vec2(1.0, -1.0),
    vec2(1.0,  1.0),
    vec2(0.0, -1.0),
    vec2(1.0,  1.0),
    vec2(0.0,  1.0)
);

noperspective out vec2 vLocalPos;
flat out vec4 vSegParams;  // (segLenPx, halfWidthPx, 0.0, 0.0)
flat out vec4 vJoinA;      // (joinNormalA.xy, bevelOutLocalA.xy)
flat out vec4 vJoinB;      // (joinNormalB.xy, bevelOutLocalB.xy)
flat out vec4 vJoinParams; // (bevelDistA, bevelDistB, useBevelA, useBevelB)
flat out uint vFlags;
flat out uint vPickId;

void emitCulled() {
    vLocalPos = vec2(0.0);
    vSegParams = vec4(0.0);
    vJoinA = vec4(0.0);
    vJoinB = vec4(0.0);
    vJoinParams = vec4(0.0);
    vFlags = 0u;
    vPickId = 0u;
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

vec3 toWorld(vec3 p) {
    vec4 wp = uLayerModel * vec4(p, 1.0);
    wp.z += uLayerParams.y;
    return wp.xyz;
}

void main() {
    uint metaFlags = aMeta.w;
    uint pickId = metaFlags & 0x00FFFFFFu;
    vec4 baseColor = unpackRgba8(aMeta.x);
    float widthRaw = uintBitsToFloat(aMeta.y);

    if (pickId == 0u || widthRaw == 0.0 || baseColor.a <= 0.0) {
        emitCulled();
        return;
    }

    uint cap = (metaFlags >> 24u) & 0x3u;
    uint join = (metaFlags >> 26u) & 0x3u;
    bool hasPrev = (metaFlags & POLY_FLAG_HAS_PREV) != 0u;
    bool hasNext = (metaFlags & POLY_FLAG_HAS_NEXT) != 0u;

    vec4 clipPrev = uPickViewProj * vec4(toWorld(aPrev), 1.0);
    vec4 clipA    = uPickViewProj * vec4(toWorld(aPosA), 1.0);
    vec4 clipB    = uPickViewProj * vec4(toWorld(aPosB), 1.0);
    vec4 clipNext = uPickViewProj * vec4(toWorld(aNext), 1.0);

    if (clipA.w <= W_CLIP && clipB.w <= W_CLIP) {
        emitCulled();
        return;
    }
    if (clipA.w <= W_CLIP) {
        float denom = clipB.w - clipA.w;
        float t = abs(denom) > 1e-12 ? clamp((W_CLIP - clipA.w) / denom, 0.0, 1.0) : 0.0;
        clipA = mix(clipA, clipB, t);
        clipA.w = W_CLIP;
        hasPrev = false;
    } else if (clipB.w <= W_CLIP) {
        float denom = clipA.w - clipB.w;
        float t = abs(denom) > 1e-12 ? clamp((W_CLIP - clipB.w) / denom, 0.0, 1.0) : 0.0;
        clipB = mix(clipB, clipA, t);
        clipB.w = W_CLIP;
        hasNext = false;
    }

    if (hasPrev && clipPrev.w <= W_CLIP) {
        float denom = clipA.w - clipPrev.w;
        if (abs(denom) > 1e-12) {
            float t = clamp((W_CLIP - clipPrev.w) / denom, 0.0, 1.0);
            clipPrev = mix(clipPrev, clipA, t);
            clipPrev.w = W_CLIP;
        } else {
            hasPrev = false;
        }
    }
    if (hasNext && clipNext.w <= W_CLIP) {
        float denom = clipB.w - clipNext.w;
        if (abs(denom) > 1e-12) {
            float t = clamp((W_CLIP - clipNext.w) / denom, 0.0, 1.0);
            clipNext = mix(clipNext, clipB, t);
            clipNext.w = W_CLIP;
        } else {
            hasNext = false;
        }
    }

    vec2 vp = max(uViewportDpi.xy, vec2(1.0));
    vec3 ndcA = clipA.xyz / clipA.w;
    vec3 ndcB = clipB.xyz / clipB.w;
    vec2 pA = (ndcA.xy * 0.5 + 0.5) * vp;
    vec2 pB = (ndcB.xy * 0.5 + 0.5) * vp;

    float midClipW = max(0.5 * (clipA.w + clipB.w), W_CLIP);
    float pxPerWorld = max(0.5 * vp.y * abs(uPickProj11) / midClipW, 1e-6);
    float dpiScale = max(uEffectParams.w, 1.0);

    float widthPx = widthRaw > 0.0 ? (widthRaw * dpiScale) : ((-widthRaw) * pxPerWorld);
    // Keep at least a 2px picking target so hairline strokes stay clickable.
    widthPx = max(widthPx, 2.0 * dpiScale);
    float halfW = widthPx * 0.5;

    vec2 delta = pB - pA;
    float lenSq = dot(delta, delta);
    bool isDegenerate = lenSq < 1e-8;
    float segLenPx = isDegenerate ? 0.0 : sqrt(lenSq);
    vec2 dir = isDegenerate ? vec2(1.0, 0.0) : (delta / segLenPx);
    vec2 perp = vec2(-dir.y, dir.x);

    if (isDegenerate) {
        hasPrev = false;
        hasNext = false;
        if (cap == POLY_CAP_FLAT) {
            emitCulled();
            return;
        }
    }

    float extendStart = AA_PAD;
    vec4 joinA = vec4(1.0, 0.0, -1.0, 0.0);
    float bevelDistA = 0.0;
    float useBevelA = 0.0;

    if (!hasPrev) {
        extendStart = (cap == POLY_CAP_FLAT) ? AA_PAD : (halfW + AA_PAD);
    } else {
        vec2 pPrev = (clipPrev.xy / clipPrev.w * 0.5 + 0.5) * vp;
        vec2 prevDelta = pA - pPrev;
        float prevLenSq = dot(prevDelta, prevDelta);
        if (prevLenSq < 1e-8) {
            hasPrev = false;
            extendStart = (cap == POLY_CAP_FLAT) ? AA_PAD : (halfW + AA_PAD);
        } else {
            vec2 tPrev = prevDelta * inversesqrt(prevLenSq);
            vec2 sumT = tPrev + dir;
            float sumLenSq = dot(sumT, sumT);
            if (join == POLY_JOIN_ROUND) {
                extendStart = halfW + AA_PAD;
            } else if (sumLenSq < 1e-6) {
                joinA = vec4(1.0, 0.0, -1.0, 0.0);
                bevelDistA = 0.0;
                useBevelA = 1.0;
                extendStart = halfW + AA_PAD;
            } else {
                vec2 tBis = sumT * inversesqrt(sumLenSq);
                float cosHalf = clamp(dot(dir, tBis), 0.0, 1.0);
                float sinHalf = sqrt(max(1.0 - cosHalf * cosHalf, 0.0));
                vec2 nPrev = vec2(-tPrev.y, tPrev.x);
                float turn = tPrev.x * dir.y - tPrev.y * dir.x;
                joinA.xy = vec2(dot(tBis, dir), dot(tBis, perp));
                if (abs(turn) < 1e-4) {
                    joinA.zw = vec2(-1.0, 0.0);
                    extendStart = AA_PAD;
                } else {
                    float side = turn >= 0.0 ? -1.0 : 1.0;
                    vec2 bNorm = side * (nPrev + perp);
                    vec2 bevelOut = bNorm * inversesqrt(max(dot(bNorm, bNorm), 1e-12));
                    joinA.zw = vec2(dot(bevelOut, dir), dot(bevelOut, perp));
                    bevelDistA = halfW * cosHalf;
                    if (join == POLY_JOIN_MITER && cosHalf >= MIN_MITER_COS) {
                        float miterExtent = halfW * (sinHalf / cosHalf);
                        extendStart = min(miterExtent, MITER_LIMIT_RATIO * halfW) + AA_PAD;
                    } else {
                        useBevelA = 1.0;
                        extendStart = halfW + AA_PAD;
                    }
                }
            }
        }
    }

    float extendEnd = AA_PAD;
    vec4 joinB = vec4(-1.0, 0.0, 1.0, 0.0);
    float bevelDistB = 0.0;
    float useBevelB = 0.0;

    if (!hasNext) {
        extendEnd = (cap == POLY_CAP_FLAT) ? AA_PAD : (halfW + AA_PAD);
    } else {
        vec2 pNext = (clipNext.xy / clipNext.w * 0.5 + 0.5) * vp;
        vec2 nextDelta = pNext - pB;
        float nextLenSq = dot(nextDelta, nextDelta);
        if (nextLenSq < 1e-8) {
            hasNext = false;
            extendEnd = (cap == POLY_CAP_FLAT) ? AA_PAD : (halfW + AA_PAD);
        } else {
            vec2 tNext = nextDelta * inversesqrt(nextLenSq);
            vec2 sumT = dir + tNext;
            float sumLenSq = dot(sumT, sumT);
            if (join == POLY_JOIN_ROUND) {
                extendEnd = halfW + AA_PAD;
            } else if (sumLenSq < 1e-6) {
                joinB = vec4(-1.0, 0.0, 1.0, 0.0);
                bevelDistB = 0.0;
                useBevelB = 1.0;
                extendEnd = halfW + AA_PAD;
            } else {
                vec2 tBis = -sumT * inversesqrt(sumLenSq);
                float cosHalf = clamp(dot(dir, -tBis), 0.0, 1.0);
                float sinHalf = sqrt(max(1.0 - cosHalf * cosHalf, 0.0));
                vec2 nNext = vec2(-tNext.y, tNext.x);
                float turn = dir.x * tNext.y - dir.y * tNext.x;
                joinB.xy = vec2(dot(tBis, dir), dot(tBis, perp));
                if (abs(turn) < 1e-4) {
                    joinB.zw = vec2(1.0, 0.0);
                    extendEnd = AA_PAD;
                } else {
                    float side = turn >= 0.0 ? -1.0 : 1.0;
                    vec2 bNorm = side * (perp + nNext);
                    vec2 bevelOut = bNorm * inversesqrt(max(dot(bNorm, bNorm), 1e-12));
                    joinB.zw = vec2(dot(bevelOut, dir), dot(bevelOut, perp));
                    bevelDistB = halfW * cosHalf;
                    if (join == POLY_JOIN_MITER && cosHalf >= MIN_MITER_COS) {
                        float miterExtent = halfW * (sinHalf / cosHalf);
                        extendEnd = min(miterExtent, MITER_LIMIT_RATIO * halfW) + AA_PAD;
                    } else {
                        useBevelB = 1.0;
                        extendEnd = halfW + AA_PAD;
                    }
                }
            }
        }
    }

    vec2 corner = QUAD_CORNERS[gl_VertexID];
    float alongPx = mix(-extendStart, segLenPx + extendEnd, corner.x);
    float acrossPx = corner.y * (halfW + AA_PAD);
    vec2 outPx = pA + dir * alongPx + perp * acrossPx;
    vec2 outNdc = (outPx / vp) * 2.0 - 1.0;

    float sParam = segLenPx > 1e-6 ? clamp(alongPx / segLenPx, 0.0, 1.0) : 0.0;
    float invWA = 1.0 / clipA.w;
    float invWB = 1.0 / clipB.w;
    float invW = mix(invWA, invWB, sParam);
    float outW = 1.0 / max(invW, 1e-8);
    float ndcZ = mix(ndcA.z, ndcB.z, sParam);

    vLocalPos = vec2(alongPx, acrossPx);
    vSegParams = vec4(segLenPx, halfW, 0.0, 0.0);
    vJoinA = joinA;
    vJoinB = joinB;
    vJoinParams = vec4(bevelDistA, bevelDistB, useBevelA, useBevelB);
    vFlags = cap | (join << 2u) | (hasPrev ? 0x40u : 0u) | (hasNext ? 0x80u : 0u);
    vPickId = pickId;

    gl_Position = vec4(outNdc * outW, ndcZ * outW, outW);
}
