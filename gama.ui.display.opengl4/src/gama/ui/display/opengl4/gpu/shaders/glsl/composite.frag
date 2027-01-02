#version 410 core

#include "common_ubo.glsl"

uniform sampler2D uSceneColor;
uniform sampler2D uSsaoTex;
uniform sampler2D uWboitAccum;
uniform sampler2D uWboitReveal;
uniform sampler2D uHaloTex;
uniform sampler2D uBloomTex;
uniform sampler2D uNormalTex;
uniform sampler2D uDepthTex;

uniform int uUseSsao;
uniform float uAoIntensity;
uniform int uUseWboit;
uniform int uUseHalo;
uniform int uUseBloom;
uniform float uBloomIntensity;
uniform int uUseOutlines;
uniform vec4 uOutlineColor;
uniform float uOutlineWidthPx;
uniform int uUseContactShadows;
uniform vec3 uContactLightDirView;
uniform float uFogDensity;
uniform vec3 uFogColor;
uniform int uUseTonemap;
uniform float uExposure;
uniform float uRimIntensity;
uniform vec3 uRimColor;
uniform float uVignette;
uniform float uDofStrength;
uniform float uFocusDistance;
uniform mat4 uInvProj;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

const vec2 OUTLINE_DIRS_4[4] = vec2[4](
    vec2( 1.0,  0.0), vec2(-1.0,  0.0), vec2( 0.0,  1.0), vec2( 0.0, -1.0)
);

const vec2 OUTLINE_OFFSETS_8[8] = vec2[8](
    vec2( 1.0,  0.0), vec2(-1.0,  0.0), vec2( 0.0,  1.0), vec2( 0.0, -1.0),
    vec2( 1.0,  1.0), vec2(-1.0,  1.0), vec2( 1.0, -1.0), vec2(-1.0, -1.0)
);

vec3 reconstructViewPos(vec2 uv, float d) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec4 v = uInvProj * ndc;
    return abs(v.w) > 1e-6 ? v.xyz / v.w : vec3(0.0, 0.0, -1e6);
}

float linearViewZ(vec2 uv, float d) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec4 v = uInvProj * ndc;
    return abs(v.w) > 1e-6 ? -v.z / v.w : 1e6;
}

vec3 decodeNormal(vec2 uv) {
    vec3 n = texture(uNormalTex, uv).rgb * 2.0 - 1.0;
    float lenSq = dot(n, n);
    return lenSq > 1e-6 ? n * inversesqrt(lenSq) : vec3(0.0, 0.0, 1.0);
}

bool sameNormal(vec3 a, vec3 b) {
    return dot(a, b) > 0.985;
}

// True when neighbour pixel `q` (normal nQ, reached from the centre by `step`) belongs to a band at most ~2 px thick
// whose far side returns to the centre's orientation nRef, either along `step` or across it.
bool isThinBand(vec2 q, vec2 step, vec3 nRef, vec3 nQ) {
    vec3 n1 = decodeNormal(clamp(q + step, vec2(0.0), vec2(1.0)));
    if (sameNormal(n1, nRef)) return true;
    if (sameNormal(n1, nQ) && sameNormal(decodeNormal(clamp(q + 2.0 * step, vec2(0.0), vec2(1.0))), nRef)) return true;
    vec2 perp = vec2(-step.y, step.x);
    vec3 nA = decodeNormal(clamp(q + perp, vec2(0.0), vec2(1.0)));
    vec3 nB = decodeNormal(clamp(q - perp, vec2(0.0), vec2(1.0)));
    return sameNormal(nA, nB) && !sameNormal(nA, nQ);
}

float outlineDepthThreshold(float refZ, float grazing, float ringRadiusPx) {
    float baseThresh = isOrtho() ? max(uWorldDims.z * 0.008, 0.35) : max(refZ * 0.025, 0.04);
    return baseThresh * max(ringRadiusPx, 1.0) * (1.0 + grazing * 6.0);
}

// Compute distance-adaptive radius (in physical pixels) and far-distance opacity fade from visible world span.
vec2 adaptiveDistanceParams(float refZ, float maxRadiusPx) {
    float projY = max(abs(uProjection[1][1]), 1e-6);
    float worldSpan = isOrtho() ? (2.0 / projY) : (2.0 * refZ / projY);
    float distRatio = worldSpan / max(uWorldDims.z, 1.0);
    float distFactor = 1.0 - smoothstep(0.25, 1.4, distRatio);
    float radiusPx = mix(1.0, maxRadiusPx, distFactor);
    float distAlpha = mix(1.0, 0.45, smoothstep(1.2, 3.5, distRatio));
    return vec2(radiusPx, distAlpha);
}

// Estimate foreground object screen-space thickness along the inward direction from its silhouette pixel.
// Returns 0.0 for tiny features (<= ~3 logical px), ~0.55 for medium features, and 1.0 for large objects.
float probeSilhouetteSize(vec2 fgUv, vec2 inwardDir, float fgZ, bool centerIsBg, float centerZ,
                          vec2 texel, float dpi) {
    vec2 dir = normalize(inwardDir);
    vec2 p1 = clamp(fgUv + dir * (3.0 * dpi) * texel, vec2(0.0), vec2(1.0));
    vec2 p2 = clamp(fgUv + dir * (8.0 * dpi) * texel, vec2(0.0), vec2(1.0));
    float d1 = texture(uDepthTex, p1).r;
    float d2 = texture(uDepthTex, p2).r;
    bool ok1 = d1 < 0.99999;
    bool ok2 = d2 < 0.99999;
    if (!centerIsBg) {
        float midZ = fgZ + max((centerZ - fgZ) * 0.5, isOrtho() ? 0.25 : fgZ * 0.02);
        if (ok1) ok1 = linearViewZ(p1, d1) < midZ;
        if (ok2) ok2 = linearViewZ(p2, d2) < midZ;
    }
    return (ok1 ? 0.55 : 0.0) + (ok2 ? 0.45 : 0.0);
}

// Estimate local surface extent around an interior crease pixel so tiny cubes soften instead of turning dark.
float probeInteriorSize(vec2 uv, float centerZ, float sameObjThresh, vec2 texel, float dpi) {
    vec2 stepUv = (4.0 * dpi) * texel;
    int sameCount = 0;
    for (int i = 0; i < 4; i++) {
        vec2 pUv = clamp(uv + OUTLINE_DIRS_4[i] * stepUv, vec2(0.0), vec2(1.0));
        float dp = texture(uDepthTex, pUv).r;
        if (dp < 0.99999) {
            float zp = linearViewZ(pUv, dp);
            if (zp < centerZ + sameObjThresh) {
                sameCount++;
            }
        }
    }
    return clamp(float(sameCount) * 0.5, 0.0, 1.0);
}

float computeScreenOutline(vec2 uv, float dC, bool bgC, float zC, vec3 nC) {
    vec2 texel = 1.0 / max(uViewportDpi.xy, vec2(1.0));
    float dpi = max(uEffectParams.w, 1.0);
    float maxRadiusPx = clamp(uOutlineWidthPx * dpi, 1.0, 5.0);
    float grazingC = bgC ? 0.0 : clamp(1.0 - abs(nC.z), 0.0, 1.0);

    // 1) Outward-biased silhouette & occlusion edge: drawn only on background or farther-surface pixels so
    //    small foreground objects never lose their colored interiors to their own outline.
    float silEdge = 0.0;
    for (int ri = 1; ri <= 5; ri++) {
        float r = float(ri);
        if (r > maxRadiusPx + 0.75) {
            break;
        }
        bool foundFg = false;
        bool cardinalHit = false;
        float bestFgZ = 1e6;
        vec2 bestFgUv = uv;
        vec2 bestDir = vec2(1.0, 0.0);
        float bestStrength = 0.0;
        float neighborWeightSum = 0.0;

        for (int i = 0; i < 8; i++) {
            float isCard = (i < 4) ? 1.0 : 0.70710678;
            float stepLen = (ri == 1) ? 1.0 : (r * isCard);
            vec2 nbUv = clamp(uv + OUTLINE_OFFSETS_8[i] * stepLen * texel, vec2(0.0), vec2(1.0));
            float dNb = texture(uDepthTex, nbUv).r;
            if (dNb >= 0.99999) {
                continue;
            }
            float zNb = linearViewZ(nbUv, dNb);
            float strength = 0.0;
            if (bgC) {
                strength = 1.0;
            } else {
                float dz = zC - zNb;
                if (dz > 0.0) {
                    float thresh = outlineDepthThreshold(zNb, grazingC, r);
                    strength = smoothstep(thresh, thresh * 1.6, dz);
                }
            }
            if (strength > 0.001) {
                if (i < 4) {
                    cardinalHit = true;
                }
                neighborWeightSum += strength * isCard;
                if (!foundFg || zNb < bestFgZ) {
                    foundFg = true;
                    bestFgZ = zNb;
                    bestFgUv = nbUv;
                    bestDir = OUTLINE_OFFSETS_8[i];
                    bestStrength = max(bestStrength, strength);
                } else {
                    bestStrength = max(bestStrength, strength);
                }
            }
        }

        if (foundFg) {
            vec2 distParams = adaptiveDistanceParams(bestFgZ, maxRadiusPx);
            float sizeFactor = probeSilhouetteSize(bestFgUv, bestDir, bestFgZ, bgC, zC, texel, dpi);
            float effRadiusPx = mix(1.0, distParams.x, sizeFactor);
            float radialCov = clamp(effRadiusPx - (r - 1.0), 0.0, 1.0);
            // Keep cardinal ring-1 silhouette spine at full ink density while feathering diagonal staircase corners
            // and outer rings smoothly via neighborWeightSum.
            float subpixelRamp = (ri == 1 && cardinalHit)
                    ? 1.0
                    : smoothstep(0.0, 2.1, neighborWeightSum);
            float coverage = radialCov * subpixelRamp;
            float sizeAlpha = mix(0.35, 1.0, sizeFactor);
            silEdge = bestStrength * coverage * distParams.y * sizeAlpha;
            break;
        }
    }

    if (bgC) {
        return silEdge;
    }

    // 2) Symmetric 4-axis interior sharp normal creases (horizontal, vertical, and both diagonals, each minus
    //    smooth curvature continuation so spheres/cylinders stay clean while angled building creases anti-alias smoothly).
    float creaseThresh = outlineDepthThreshold(zC, grazingC, 1.0) * 1.5;
    float creaseRaw = 0.0;
    const vec2 CREASE_AXES[4] = vec2[4](
        vec2(1.0, 0.0), vec2(0.0, 1.0), vec2(1.0, 1.0), vec2(-1.0, 1.0)
    );
    // Sub-pixel bands: a surface at most ~2 px thick whose two sides share one orientation (e.g. the 0.2-unit side wall
    // of a road slab, or a building wall seen from above) only rasterizes in some runs, so inking its creases yields
    // dashed lines. Creases on or against such bands are skipped; real silhouettes and drawn borders still outline them.
    vec3 nPosA[4];
    vec3 nNegA[4];
    bool okPosA[4];
    bool okNegA[4];
    for (int a = 0; a < 4; a++) {
        vec2 axis = CREASE_AXES[a];
        vec2 uvPos = clamp(uv + axis * texel, vec2(0.0), vec2(1.0));
        vec2 uvNeg = clamp(uv - axis * texel, vec2(0.0), vec2(1.0));
        float dPos = texture(uDepthTex, uvPos).r;
        float dNeg = texture(uDepthTex, uvNeg).r;
        okPosA[a] = dPos < 0.99999 && abs(linearViewZ(uvPos, dPos) - zC) < creaseThresh;
        okNegA[a] = dNeg < 0.99999 && abs(linearViewZ(uvNeg, dNeg) - zC) < creaseThresh;
        nPosA[a] = okPosA[a] ? decodeNormal(uvPos) : nC;
        nNegA[a] = okNegA[a] ? decodeNormal(uvNeg) : nC;
        if (!sameNormal(nC, nPosA[a]) && !sameNormal(nC, nNegA[a]) && sameNormal(nPosA[a], nNegA[a])) {
            return silEdge; // the centre pixel is itself a 1-px band
        }
    }
    for (int a = 0; a < 2; a++) {
        vec2 axis = CREASE_AXES[a];
        vec3 nPos2 = decodeNormal(clamp(uv + axis * (2.0 * texel), vec2(0.0), vec2(1.0)));
        vec3 nNeg2 = decodeNormal(clamp(uv - axis * (2.0 * texel), vec2(0.0), vec2(1.0)));
        bool firstOfTwo = sameNormal(nC, nPosA[a]) && !sameNormal(nC, nNegA[a]) && !sameNormal(nC, nPos2)
                && sameNormal(nNegA[a], nPos2);
        bool secondOfTwo = sameNormal(nC, nNegA[a]) && !sameNormal(nC, nPosA[a]) && !sameNormal(nC, nNeg2)
                && sameNormal(nPosA[a], nNeg2);
        if (firstOfTwo || secondOfTwo) {
            return silEdge; // the centre pixel belongs to a 2-px band
        }
    }

    for (int a = 0; a < 4; a++) {
        vec2 axis = CREASE_AXES[a];
        float axisWeight = (a < 2) ? 1.0 : 0.78;
        vec3 nPos = nPosA[a];
        vec3 nNeg = nNegA[a];
        bool okPos = okPosA[a];
        bool okNeg = okNegA[a];
        if (okPos) {
            vec3 df = nPos - nC;
            float lenDf = length(df);
            float cont = (okNeg && lenDf > 1e-4) ? max(0.0, dot(df, nC - nNeg) / lenDf) : 0.0;
            float c = max(0.0, lenDf - cont) * axisWeight;
            if (c > creaseRaw && (c < 0.36 || !isThinBand(uv + axis * texel, axis * texel, nC, nPos))) {
                creaseRaw = c;
            }
        }
        if (okNeg) {
            vec3 db = nC - nNeg;
            float lenDb = length(db);
            float cont = (okPos && lenDb > 1e-4) ? max(0.0, dot(nPos - nC, db) / lenDb) : 0.0;
            float c = max(0.0, lenDb - cont) * axisWeight;
            if (c > creaseRaw && (c < 0.36 || !isThinBand(uv - axis * texel, -axis * texel, nC, nNeg))) {
                creaseRaw = c;
            }
        }
    }

    float creaseEdge = smoothstep(0.36, 0.84, creaseRaw);
    if (creaseEdge > 0.001) {
        vec2 distParams = adaptiveDistanceParams(zC, maxRadiusPx);
        float interiorSize = probeInteriorSize(uv, zC, creaseThresh * 2.5, texel, dpi);
        float sizeAlpha = mix(0.40, 1.0, interiorSize);
        creaseEdge *= 0.78 * distParams.y * sizeAlpha;
    }

    return max(silEdge, creaseEdge);
}

// Short 6-step screen-space ray march toward the primary light to ground small agents and fill shadow-bias gaps.
float computeContactShadow(vec2 uv, float dC, float zC, vec3 nC) {
    float nDotL = dot(nC, uContactLightDirView);
    if (nDotL <= 0.05) {
        return 1.0;
    }
    vec3 viewPos = reconstructViewPos(uv, dC);
    float rayLen = clamp(zC * 0.032, 0.04, max(uWorldDims.z * 0.015, 0.45));
    float minBias = max(rayLen * 0.12, zC * 0.0018);
    float maxThick = rayLen * 1.45;

    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float occ = 0.0;
    for (int i = 1; i <= 6; i++) {
        float t = (float(i) - 0.5 + 0.5 * ign) / 6.0;
        vec3 samplePos = viewPos + uContactLightDirView * (rayLen * t);
        vec4 clip = uProjection * vec4(samplePos, 1.0);
        if (clip.w <= 1e-6) {
            continue;
        }
        vec2 sUv = (clip.xy / clip.w) * 0.5 + 0.5;
        if (sUv.x < 0.0 || sUv.x > 1.0 || sUv.y < 0.0 || sUv.y > 1.0) {
            break;
        }
        float dHit = texture(uDepthTex, sUv).r;
        if (dHit >= 0.99999) {
            continue;
        }
        float hitZ = linearViewZ(sUv, dHit);
        float sampleZ = -samplePos.z;
        float dz = sampleZ - hitZ;
        if (dz > minBias && dz < maxThick) {
            float hitWeight = (1.0 - t) * smoothstep(maxThick, minBias, dz);
            occ = max(occ, hitWeight);
        }
    }
    float fade = smoothstep(0.05, 0.25, nDotL);
    return mix(1.0, 0.76, occ * fade);
}

// Compute focal depth half-span around uFocusDistance; widens at gentle uDofStrength and narrows smoothly toward 4.0.
// Do not floor against uWorldDims.z: on large city maps where focusDist << world size, that kept the whole scene sharp.
float computeDofFocusRange(float focusDist) {
    float normDof = clamp(uDofStrength / 4.0, 0.0, 1.0);
    float curve = pow(normDof, 0.65);
    float apertureSpan = mix(0.62, 0.12, curve);
    return max(focusDist * apertureSpan, 1.0);
}

// Compute circle of confusion in [0, 1] around the active camera's target focus distance.
float computeDofCoc(float z, bool isBg) {
    float focusDist = max(uFocusDistance, 0.5);
    float focusRange = computeDofFocusRange(focusDist);
    float raw = isBg ? 1.0 : clamp(abs(z - focusDist) / focusRange, 0.0, 1.0);
    return smoothstep(0.10, 0.85, raw);
}

// Single-pass 24-tap Vogel-disk depth-aware DoF blur using bilinear scene color fetches.
vec3 computeDofColor(vec2 uv, float zC, bool bgC, float cocC, vec3 centerColor) {
    float dpi = max(uEffectParams.w, 1.0);
    float normDof = clamp(uDofStrength / 4.0, 0.0, 1.0);
    float maxBlurPx = clamp(24.0 * pow(normDof, 0.72) * dpi, 0.0, 36.0);
    if (maxBlurPx < 0.35 || (cocC < 0.005 && bgC)) {
        return centerColor;
    }
    vec2 texel = 1.0 / max(uViewportDpi.xy, vec2(1.0));
    float focusRange = computeDofFocusRange(max(uFocusDistance, 0.5));
    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float rotAngle = ign * 6.2831853;

    // Keep the center pixel dominant only at very low CoC so out-of-focus tilt-shift bands blur decisively.
    float centerWeight = mix(10.0, 0.5, smoothstep(0.0, 0.5, cocC));
    vec3 accum = centerColor * centerWeight;
    float weightSum = centerWeight;
    // Keep a small probe radius on sharp pixels solely so closer out-of-focus foreground occluders feather smoothly.
    float diskRadiusPx = max(cocC, 0.25) * maxBlurPx;
    for (int i = 0; i < 24; i++) {
        float fi = float(i) + 0.5;
        float rNorm = sqrt(fi / 24.0);
        float theta = fi * 2.39996323 + rotAngle;
        vec2 dir = vec2(cos(theta), sin(theta));
        float radiusPx = diskRadiusPx * rNorm;
        vec2 sUv = clamp(uv + dir * radiusPx * texel, vec2(0.0), vec2(1.0));

        float dS = texture(uDepthTex, sUv).r;
        bool bgS = dS >= 0.99999;
        float zS = bgS ? 1e6 : linearViewZ(sUv, dS);
        float cocS = computeDofCoc(zS, bgS);

        // Allow out-of-focus foreground to feather over sharp backgrounds, while keeping in-focus pixels (cocC ~ 0)
        // untouched by same-depth or farther taps.
        bool isCloserFg = zS < zC - focusRange * 0.15;
        float sampleWeight = isCloserFg ? (cocS * 0.65) : ((cocC < 0.005) ? 0.0 : max(cocC * 0.75, min(cocC, cocS)));
        if (sampleWeight > 0.001) {
            accum += texture(uSceneColor, sUv).rgb * sampleWeight;
            weightSum += sampleWeight;
        }
    }
    return accum / weightSum;
}

vec3 acesToneMap(vec3 x) {
    vec3 v = max(x, vec3(0.0));
    return clamp((v * (2.51 * v + 0.03)) / (v * (2.43 * v + 0.59) + 0.14), 0.0, 1.0);
}

void main() {
    vec3 color = texture(uSceneColor, vUv).rgb;

    bool needDepth = (uUseOutlines != 0) || (uUseContactShadows != 0) || (uFogDensity > 0.0)
            || (uRimIntensity > 0.0) || (uDofStrength > 0.0) || (uUseTonemap != 0)
            || (abs(uExposure - 1.0) > 1e-3);
    float dC = needDepth ? texture(uDepthTex, vUv).r : 1.0;
    bool bgC = dC >= 0.99999;
    float zC = (needDepth && !bgC) ? linearViewZ(vUv, dC) : 1e6;
    bool needNormal = !bgC && ((uUseOutlines != 0) || (uUseContactShadows != 0) || (uRimIntensity > 0.0));
    vec3 nC = needNormal ? decodeNormal(vUv) : vec3(0.0, 0.0, 1.0);

    float coc = 0.0;
    if (uDofStrength > 0.0) {
        coc = computeDofCoc(zC, bgC);
        color = computeDofColor(vUv, zC, bgC, coc, color);
    }

    if (uUseSsao != 0 && !bgC) {
        float ssao = clamp(texture(uSsaoTex, vUv).r, 0.08, 1.0);
        color *= pow(ssao, clamp(uAoIntensity, 0.0, 2.0));
    }

    if (uUseContactShadows != 0 && !bgC) {
        color *= computeContactShadow(vUv, dC, zC, nC);
    }

    bool touchedBg = false;
    if (uUseOutlines != 0) {
        float edge = computeScreenOutline(vUv, dC, bgC, zC, nC) * (1.0 - coc * 0.85);
        if (edge > 0.001) {
            color = mix(color, uOutlineColor.rgb, edge * clamp(uOutlineColor.a, 0.0, 1.0));
            touchedBg = true;
        }
    }

    if (uUseWboit != 0) {
        vec4 accum = texture(uWboitAccum, vUv);
        float reveal = clamp(texture(uWboitReveal, vUv).r, 0.0, 1.0);
        if (reveal < 0.999) {
            vec3 avg = accum.rgb / max(accum.a, 1e-5);
            color = mix(avg, color, reveal);
            touchedBg = true;
        }
    }

    if (uRimIntensity > 0.0 && !bgC) {
        float rim = pow(clamp(1.0 - abs(nC.z), 0.0, 1.0), 4.5);
        color += uRimColor * (rim * uRimIntensity * 0.48 * (1.0 - coc * 0.7));
    }

    vec3 bloomAdd = vec3(0.0);
    if (uUseBloom != 0) {
        bloomAdd = texture(uBloomTex, vUv).rgb * (uBloomIntensity * 0.55);
        color += bloomAdd;
    }

    // Apply camera exposure across the rendered frame; apply ACES filmic tone mapping to lit scene pixels
    // (or everywhere when exposure != 1.0) so default white display backgrounds stay pure white at exposure 1.0.
    bool hasCustomExposure = abs(uExposure - 1.0) > 1e-3;
    if (hasCustomExposure) {
        color *= uExposure;
    }
    bool applyTonemap = (uUseTonemap != 0) && (!bgC || touchedBg || hasCustomExposure || dot(bloomAdd, bloomAdd) > 1e-6);
    if (applyTonemap) {
        color = acesToneMap(color);
    }

    if (uFogDensity > 0.0 && !bgC) {
        float refSpan = max(uWorldDims.z, max(uFocusDistance * 1.15, 1.0));
        float fogDist = zC / refSpan;
        float dFog = max(fogDist - 0.30, 0.0) * uFogDensity;
        float fogFactor = clamp(1.0 - exp(-(dFog * dFog) * 0.32), 0.0, 0.96);
        color = mix(color, uFogColor, fogFactor);
    }

    if (uUseHalo != 0) {
        vec4 halo = texture(uHaloTex, vUv);
        color = mix(color, halo.rgb, clamp(halo.a, 0.0, 1.0));
    }

    if (uVignette > 0.0) {
        vec2 centered = vUv * 2.0 - 1.0;
        float distSq = dot(centered, centered);
        float vig = smoothstep(0.68, 2.20, distSq);
        color *= 1.0 - vig * clamp(uVignette * 0.45, 0.0, 0.92);
    }

    vec3 finalRgb = clamp(color, 0.0, 1.0);
    // Pack perceptual Rec. 709 luma into alpha for the subsequent post-composite FXAA 3.11 edge-span pass.
    float luma = dot(sqrt(finalRgb), vec3(0.299, 0.587, 0.114));
    oColor = vec4(finalRgb, luma);
}
