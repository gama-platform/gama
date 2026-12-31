#version 410 core

#include "common_ubo.glsl"
#include "lighting.glsl"

uniform sampler2D uHeightTex;
uniform sampler2D uColorTex;
uniform sampler2D uSurfaceTex;
uniform sampler2DArray uAtlasTexture;

uniform int uCols;
uniform int uRows;
uniform float uAbove;
uniform int uHasAbove;
uniform int uTriangulated;
uniform int uWireframe;
uniform int uLit;
uniform int uUseColorTex;
uniform int uUseSurfaceTex;
uniform int uUseAtlas;
uniform float uAtlasLayer;
uniform vec4 uAtlasUvRect;
uniform vec4 uBorderColor;
uniform float uIsolineStep;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vViewNormal;
in vec2 vCellUV;
in vec2 vWorldUV;
in vec2 vColorUV;
in float vElevation;
flat in ivec2 vCellCoord;

#ifdef WBOIT
layout(location = 0) out vec4 oAccum;
layout(location = 1) out float oReveal;
#else
layout(location = 0) out vec4 oColor;
layout(location = 1) out vec4 oNormal;
layout(location = 2) out vec4 oHaloMask;
#endif

bool isInvalidHeight(float h) {
    return isnan(h) || (uHasAbove != 0 && h < uAbove);
}

bool neighborCrossesBand(int cx, int cy, float myBand) {
    if (cx < 0 || cx >= uCols || cy < 0 || cy >= uRows) {
        return false;
    }
    float nh = texelFetch(uHeightTex, ivec2(cx, cy), 0).r;
    if (isInvalidHeight(nh)) {
        return false;
    }
    return floor(nh / uIsolineStep) != myBand;
}

void main() {
    // Evaluate all screen-space derivatives in uniform control flow prior to any discard.
    vec2 cellFw = max(fwidth(vCellUV), vec2(1e-6));
    float diagVal = vCellUV.x + vCellUV.y - 1.0;
    float diagFw = max(fwidth(diagVal), 1e-6);
    float elevGrad = length(vec2(dFdx(vElevation), dFdy(vElevation)));

    vec4 cellColor = uUseColorTex != 0 ? texture(uColorTex, vColorUV) : vec4(1.0);
    vec4 surfColor = vec4(1.0);
    if (uUseSurfaceTex != 0) {
        if (uUseAtlas != 0) {
            vec2 atlasUv = vWorldUV * uAtlasUvRect.zw + uAtlasUvRect.xy;
            surfColor = texture(uAtlasTexture, vec3(atlasUv, uAtlasLayer));
        } else {
            surfColor = texture(uSurfaceTex, vWorldUV);
        }
    }
    vec4 baseColor = cellColor * surfColor;

    float dLeft = vCellUV.x / cellFw.x;
    float dRight = (1.0 - vCellUV.x) / cellFw.x;
    float dTop = vCellUV.y / cellFw.y;
    float dBottom = (1.0 - vCellUV.y) / cellFw.y;
    float edgePx = min(min(dLeft, dRight), min(dTop, dBottom));
    if (uTriangulated != 0) {
        edgePx = min(edgePx, abs(diagVal) / diagFw);
    }

    bool wantWireframe = (uWireframe != 0) || isWireframe();
    bool wantBorder = uBorderColor.a > 0.0;
    float lineCov = (wantWireframe || wantBorder) ? (1.0 - smoothstep(0.35, 1.35, edgePx)) : 0.0;

    vec3 outRgb;
    float outA;
    if (wantWireframe) {
        vec4 wireColor = wantBorder ? uBorderColor : (uUseColorTex != 0 ? cellColor : vec4(0.0, 0.0, 0.0, 1.0));
        outRgb = wireColor.rgb;
        outA = wireColor.a * lineCov;
    } else {
        vec3 litRgb = (uLit != 0 && isLightingOn())
            ? computeFragmentLighting(baseColor.rgb, vWorldPos, vWorldNormal, gl_FrontFacing)
            : baseColor.rgb;
        outRgb = litRgb;
        outA = baseColor.a;

        if (uIsolineStep > 0.0) {
            float isoCov = 0.0;
            if (uTriangulated != 0) {
                if (elevGrad > 1e-6) {
                    float isoGrad = elevGrad / uIsolineStep;
                    float isoDist = abs(fract(vElevation / uIsolineStep - 0.5) - 0.5) / max(isoGrad, 1e-6);
                    isoCov = 1.0 - smoothstep(0.0, 1.3, isoDist);
                }
            } else {
                float myBand = floor(texelFetch(uHeightTex, vCellCoord, 0).r / uIsolineStep);
                float isoPx = 1e6;
                if (dLeft < 2.0 && neighborCrossesBand(vCellCoord.x - 1, vCellCoord.y, myBand)) {
                    isoPx = min(isoPx, dLeft);
                }
                if (dRight < 2.0 && neighborCrossesBand(vCellCoord.x + 1, vCellCoord.y, myBand)) {
                    isoPx = min(isoPx, dRight);
                }
                if (dTop < 2.0 && neighborCrossesBand(vCellCoord.x, vCellCoord.y - 1, myBand)) {
                    isoPx = min(isoPx, dTop);
                }
                if (dBottom < 2.0 && neighborCrossesBand(vCellCoord.x, vCellCoord.y + 1, myBand)) {
                    isoPx = min(isoPx, dBottom);
                }
                isoCov = 1.0 - smoothstep(0.35, 1.35, isoPx);
            }
            if (isoCov > 0.0) {
                float luma = dot(outRgb, vec3(0.299, 0.587, 0.114));
                vec3 isoColor = luma > 0.35 ? vec3(0.08) : vec3(0.92);
                outRgb = mix(outRgb, isoColor, isoCov * 0.85);
            }
        }

        if (wantBorder && lineCov > 0.0) {
            float ba = uBorderColor.a * lineCov;
            float combinedA = ba + outA * (1.0 - ba);
            outRgb = (uBorderColor.rgb * ba + outRgb * outA * (1.0 - ba)) / max(combinedA, 1e-6);
            outA = combinedA;
        }
    }

    // Multiply layer opacity (layerAlpha * sliceFadeAlpha) strictly once per fragment.
    float finalAlpha = outA * uLayerParams.x;
    if (finalAlpha <= 0.02) {
        discard;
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
    oHaloMask = vec4(0.0);
#endif
}
