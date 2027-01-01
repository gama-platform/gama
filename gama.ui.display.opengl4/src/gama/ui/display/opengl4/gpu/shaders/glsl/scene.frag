#version 410 core

#include "common_ubo.glsl"
#include "lighting.glsl"

uniform sampler2D uTexture;
uniform sampler2DArray uAtlasTexture;
uniform int uUseAtlas;
uniform float uAtlasLayer;
uniform int uPremultiplyTex;
uniform int uForceTextured;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vViewNormal;
in vec4 vColor;
in vec2 vTexCoord;
flat in uint vFlags;
in vec4 vHaloColor;
in float vHaloWidth;
in float vGlow;

#ifdef WBOIT
layout(location = 0) out vec4 oAccum;
layout(location = 1) out float oReveal;
#else
layout(location = 0) out vec4 oColor;
layout(location = 1) out vec4 oNormal;
layout(location = 2) out vec4 oHaloMask;
#endif

void main() {
    bool useTex = (uForceTextured != 0) || ((vFlags & FLAG_TEXTURED) != 0u);
    vec4 texel = vec4(1.0);
    if (useTex) {
        if (uUseAtlas != 0) {
            texel = texture(uAtlasTexture, vec3(vTexCoord, uAtlasLayer));
        } else {
            texel = texture(uTexture, vTexCoord);
        }
    }

    vec4 baseColor = texel * vColor * uTintParams;
    // Multiply layer opacity (layerAlpha * sliceFadeAlpha) strictly once per fragment.
    baseColor.a *= uLayerParams.x;
    if (baseColor.a <= 0.01) {
        discard;
    }

    bool useLit = ((vFlags & FLAG_LIT) != 0u) && isLightingOn();
    vec3 rgb = useLit ? computeFragmentLighting(baseColor.rgb, vWorldPos, vWorldNormal, gl_FrontFacing) : baseColor.rgb;

#ifdef WBOIT
    // rgb before colorScale is straight alpha; baseColor.a is final alpha (matches McGuire & Bavoil 2013).
    float wboitAlpha = clamp(baseColor.a, 0.0, 1.0);
    float wboitWeight = computeWboitWeight(wboitAlpha, gl_FragCoord.z, gl_FragCoord.w);
    oAccum = vec4(rgb * wboitAlpha, wboitAlpha) * wboitWeight;
    oReveal = wboitAlpha;
#else
    bool premul = (uPremultiplyTex != 0) || ((vFlags & FLAG_PREMULTIPLY) != 0u);
    float colorScale = (useTex && premul) ? texel.a : 1.0;

    // Self-luminous HDR boost on emissive shapes so glow shines cleanly in dark scenes and feeds Dual-Kawase bloom
    // across the full [0..8] glow range without 8-bit clamping.
    vec3 outRgb = rgb * colorScale;
    if (vGlow > 0.0 && vHaloWidth <= 0.0) {
        outRgb += baseColor.rgb * (vGlow * 0.65);
    }
    oColor = vec4(outRgb, baseColor.a);

    float vnLenSq = dot(vViewNormal, vViewNormal);
    vec3 viewN = vnLenSq > 1e-12 ? vViewNormal * inversesqrt(vnLenSq) : vec3(0.0, 0.0, 1.0);
    if (!gl_FrontFacing) {
        viewN = -viewN;
    }
    oNormal = vec4(viewN * 0.5 + 0.5, 1.0);

    if (vHaloWidth > 0.0) {
        oHaloMask = vec4(vHaloColor.rgb, clamp(vHaloWidth / 32.0, 0.0, 1.0));
    } else if ((vFlags & FLAG_SELECTED) != 0u) {
        vec3 selRgb = vHaloColor.a > 0.0 ? vHaloColor.rgb : vec3(1.0, 0.85, 0.2);
        oHaloMask = vec4(selRgb, 4.0 / 32.0);
    } else if (vGlow > 0.0) {
        oHaloMask = vec4(clamp(baseColor.rgb * vGlow, 0.0, 1.0), 0.0);
    } else {
        oHaloMask = vec4(0.0);
    }
#endif
}
