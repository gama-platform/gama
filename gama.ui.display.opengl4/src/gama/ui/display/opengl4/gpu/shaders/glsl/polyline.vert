#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec3 aPrev;
layout(location = 1) in vec3 aPosA;
layout(location = 2) in vec3 aPosB;
layout(location = 3) in vec3 aNext;
layout(location = 4) in uvec4 aMeta; // (.x = rgba8, .y = floatBits(widthPx), .z = floatBits(distA), .w = flags|pickId)

const float W_CLIP = 1e-4;
const float AA_PAD = 1.85;
const float MIN_AA_WIDTH_PX = 1.25;
const float MITER_LIMIT_RATIO = 4.0;
const float MIN_MITER_COS = 1.0 / MITER_LIMIT_RATIO; // 0.25 => miter distance <= 4.0 * halfWidth

const uint POLY_CAP_ROUND   = 0u;
const uint POLY_CAP_FLAT    = 1u;
const uint POLY_CAP_SQUARE  = 2u;
const uint POLY_JOIN_ROUND  = 0u;
const uint POLY_JOIN_MITER  = 1u;
const uint POLY_JOIN_BEVEL  = 2u;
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
out float vDistWorld;
flat out vec4 vColor;
flat out vec4 vSegParams;  // (segLenPx, halfWidthPx, pxPerWorld, 0.0)
flat out vec4 vJoinA;      // (joinNormalA.xy, bevelOutLocalA.xy)
flat out vec4 vJoinB;      // (joinNormalB.xy, bevelOutLocalB.xy)
flat out vec4 vJoinParams; // (bevelDistA, bevelDistB, useBevelA, useBevelB)
flat out uint vFlags;      // cap(0..1) | join(2..3) | style(4..5) | hasPrev(6) | hasNext(7)

void emitCulled() {
    vLocalPos = vec2(0.0);
    vDistWorld = 0.0;
    vColor = vec4(0.0);
    vSegParams = vec4(0.0);
    vJoinA = vec4(0.0);
    vJoinB = vec4(0.0);
    vJoinParams = vec4(0.0);
    vFlags = 0u;
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

vec3 toWorld(vec3 p) {
    vec4 wp = uLayerModel * vec4(p, 1.0);
    wp.z += uLayerParams.y;
    return wp.xyz;
}

void main() {
    vec4 baseColor = unpackRgba8(aMeta.x);
    float widthRaw = uintBitsToFloat(aMeta.y);
    float distStart = uintBitsToFloat(aMeta.z);
    uint metaFlags = aMeta.w;

    uint cap = (metaFlags >> 24u) & 0x3u;
    uint join = (metaFlags >> 26u) & 0x3u;
    uint style = (metaFlags >> 28u) & 0x3u;
    bool hasPrev = (metaFlags & POLY_FLAG_HAS_PREV) != 0u;
    bool hasNext = (metaFlags & POLY_FLAG_HAS_NEXT) != 0u;

    if (widthRaw == 0.0 || baseColor.a <= 0.0) {
        emitCulled();
        return;
    }

    vec3 wA = toWorld(aPosA);
    vec3 wB = toWorld(aPosB);
    float worldSegLen = length(wB - wA);
    float distEnd = distStart + worldSegLen;

    vec4 clipPrev = uViewProj * vec4(toWorld(aPrev), 1.0);
    vec4 clipA    = uViewProj * vec4(wA, 1.0);
    vec4 clipB    = uViewProj * vec4(wB, 1.0);
    vec4 clipNext = uViewProj * vec4(toWorld(aNext), 1.0);

    // Near-plane clipping guard: collapse if both endpoints are behind the eye plane; otherwise intersect w = W_CLIP.
    if (clipA.w <= W_CLIP && clipB.w <= W_CLIP) {
        emitCulled();
        return;
    }
    if (clipA.w <= W_CLIP) {
        float denom = clipB.w - clipA.w;
        float t = abs(denom) > 1e-12 ? clamp((W_CLIP - clipA.w) / denom, 0.0, 1.0) : 0.0;
        clipA = mix(clipA, clipB, t);
        clipA.w = W_CLIP;
        distStart = mix(distStart, distEnd, t);
        hasPrev = false;
    } else if (clipB.w <= W_CLIP) {
        float denom = clipA.w - clipB.w;
        float t = abs(denom) > 1e-12 ? clamp((W_CLIP - clipB.w) / denom, 0.0, 1.0) : 0.0;
        clipB = mix(clipB, clipA, t);
        clipB.w = W_CLIP;
        distEnd = mix(distEnd, distStart, t);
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

    // Direction-independent isotropic pixels-per-world-unit scale at the segment midpoint (works for ortho & persp).
    float midClipW = max(0.5 * (clipA.w + clipB.w), W_CLIP);
    float pxPerWorld = max(0.5 * vp.y * abs(uProjection[1][1]) / midClipW, 1e-6);
    float dpiScale = max(uEffectParams.w, 1.0);

    float widthPx = widthRaw > 0.0 ? (widthRaw * dpiScale) : ((-widthRaw) * pxPerWorld);
    float widthAlpha = 1.0;
    if (widthPx < MIN_AA_WIDTH_PX) {
        widthAlpha = clamp(widthPx / MIN_AA_WIDTH_PX, 0.0, 1.0);
        widthPx = MIN_AA_WIDTH_PX;
    }
    float halfW = widthPx * 0.5;

    // Zero-length / degenerate segment guard: fall back to a horizontal axis so dots render cleanly without NaN.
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
                // Populate bisector normal for round joins too so translucent segments can clip overlapping disks.
                if (sumLenSq >= 1e-6) {
                    vec2 tBis = sumT * inversesqrt(sumLenSq);
                    joinA.xy = vec2(dot(tBis, dir), dot(tBis, perp));
                }
            } else if (sumLenSq < 1e-6) {
                // Exact 180-degree reversal: clamp to flat bevel at vertex A instead of spiking.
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
                    bevelDistA = 0.0;
                    useBevelA = 0.0;
                    extendStart = AA_PAD;
                } else {
                    float side = turn >= 0.0 ? -1.0 : 1.0;
                    vec2 bNorm = side * (nPrev + perp);
                    vec2 bevelOut = bNorm * inversesqrt(max(dot(bNorm, bNorm), 1e-12));
                    joinA.zw = vec2(dot(bevelOut, dir), dot(bevelOut, perp));
                    bevelDistA = halfW * cosHalf;

                    // Clamp acute-angle miter length to 4.0 * halfWidth, falling back to bevel beyond the limit.
                    if (join == POLY_JOIN_MITER && cosHalf >= MIN_MITER_COS) {
                        useBevelA = 0.0;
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
                // Populate bisector normal for round joins too so translucent segments can clip overlapping disks.
                if (sumLenSq >= 1e-6) {
                    vec2 tBis = -sumT * inversesqrt(sumLenSq);
                    joinB.xy = vec2(dot(tBis, dir), dot(tBis, perp));
                }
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
                    bevelDistB = 0.0;
                    useBevelB = 0.0;
                    extendEnd = AA_PAD;
                } else {
                    float side = turn >= 0.0 ? -1.0 : 1.0;
                    vec2 bNorm = side * (perp + nNext);
                    vec2 bevelOut = bNorm * inversesqrt(max(dot(bNorm, bNorm), 1e-12));
                    joinB.zw = vec2(dot(bevelOut, dir), dot(bevelOut, perp));
                    bevelDistB = halfW * cosHalf;

                    if (join == POLY_JOIN_MITER && cosHalf >= MIN_MITER_COS) {
                        useBevelB = 0.0;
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

    // Clamped perspective-correct depth and w along the segment so cap/join overhangs never extrapolate behind w = 0.
    float sParam = segLenPx > 1e-6 ? clamp(alongPx / segLenPx, 0.0, 1.0) : 0.0;
    float invWA = 1.0 / clipA.w;
    float invWB = 1.0 / clipB.w;
    float invW = mix(invWA, invWB, sParam);
    float outW = 1.0 / max(invW, 1e-8);
    float ndcZ = mix(ndcA.z, ndcB.z, sParam);
    // Pull 3D world polylines slightly toward the eye by the world-space half-width of their screen-expanded AA
    // ribbon so coplanar 3D mesh borders and road markings never lose their inner AA feather to host-face z-fighting.
    if (!isMapOrder()) {
        float ribbonWorldSpan = (halfW + AA_PAD) * 2.2 / pxPerWorld;
        if (isOrtho()) {
            ndcZ = clamp(ndcZ + uProjection[2][2] * ribbonWorldSpan - 4e-5, -1.0, 1.0);
        } else {
            float biasWorld = min(ribbonWorldSpan + outW * 0.0015, outW * 0.025);
            float biasedEyeZ = max(max(uWorldDims.w * 0.5, W_CLIP), outW - biasWorld);
            ndcZ = clamp(ndcZ + uProjection[3][2] * (1.0 / biasedEyeZ - 1.0 / outW), -1.0, 1.0);
        }
    }
    float tWorld = segLenPx > 1e-6 ? clamp((sParam * invWB) / max(invW, 1e-8), 0.0, 1.0) : 0.0;

    vLocalPos = vec2(alongPx, acrossPx);
    vDistWorld = mix(distStart, distEnd, tWorld);
    vColor = vec4(baseColor.rgb, baseColor.a * widthAlpha);
    vSegParams = vec4(segLenPx, halfW, pxPerWorld, 0.0);
    vJoinA = joinA;
    vJoinB = joinB;
    vJoinParams = vec4(bevelDistA, bevelDistB, useBevelA, useBevelB);
    vFlags = cap | (join << 2u) | (style << 4u) | (hasPrev ? 0x40u : 0u) | (hasNext ? 0x80u : 0u);

    gl_Position = vec4(outNdc * outW, ndcZ * outW, outW);
}
