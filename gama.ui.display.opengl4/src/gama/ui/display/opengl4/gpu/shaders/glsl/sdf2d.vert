#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec4 aCenterHalfW; // (cx, cy, cz, halfW)
layout(location = 1) in vec4 aSizeParams;  // (halfH, cornerRadius, borderWidthPx, haloWidthPx)
layout(location = 2) in uvec4 aMeta;       // (fillRgba8, borderRgba8, haloRgba8, flagsAndPickId)

const uint SDF_FLAG_FILLED   = 1u << 24u;
const uint SDF_FLAG_BORDER   = 1u << 25u;
const uint SDF_FLAG_HALO     = 1u << 26u;
const uint SDF_FLAG_SELECTED = 1u << 27u;
const uint SDF_FLAG_LIT      = 1u << 28u;
const uint SDF_FLAG_CIRCLE   = 1u << 29u;

const float AA_PAD_PX = 2.0;

const vec2 QUAD_CORNERS[6] = vec2[6](
    vec2(-1.0, -1.0),
    vec2( 1.0, -1.0),
    vec2( 1.0,  1.0),
    vec2(-1.0, -1.0),
    vec2( 1.0,  1.0),
    vec2(-1.0,  1.0)
);

out vec2 vLocalPos;
out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vViewNormal;
flat out vec2 vHalfSize;
flat out float vCornerRadius;
flat out float vBorderWidthPx;
flat out float vHaloWidthPx;
flat out vec4 vFillColor;
flat out vec4 vBorderColor;
flat out vec4 vHaloColor;
flat out uint vFlags;

void main() {
    uint flags = aMeta.w;
    float halfW = max(aCenterHalfW.w, 0.0);
    float halfH = max(aSizeParams.x, 0.0);
    float dpiScale = max(uEffectParams.w, 1.0);

    float borderPx = ((flags & SDF_FLAG_BORDER) != 0u) ? max(aSizeParams.z, 0.0) * dpiScale : 0.0;
    float haloPx = ((flags & SDF_FLAG_HALO) != 0u) ? max(aSizeParams.w, 0.0) * dpiScale : 0.0;
    float padPx = max(borderPx, haloPx) + AA_PAD_PX;

    if (halfW <= 0.0 && halfH <= 0.0 && borderPx <= 0.0) {
        vLocalPos = vec2(0.0);
        vWorldPos = vec3(0.0);
        vWorldNormal = vec3(0.0, 0.0, 1.0);
        vViewNormal = vec3(0.0, 0.0, 1.0);
        vHalfSize = vec2(0.0);
        vCornerRadius = 0.0;
        vBorderWidthPx = 0.0;
        vHaloWidthPx = 0.0;
        vFillColor = vec4(0.0);
        vBorderColor = vec4(0.0);
        vHaloColor = vec4(0.0);
        vFlags = 0u;
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec4 centerWorld4 = uLayerModel * vec4(aCenterHalfW.xyz, 1.0);
    centerWorld4.z += uLayerParams.y;
    vec4 centerClip = uViewProj * centerWorld4;

    vec2 vp = max(uViewportDpi.xy, vec2(1.0));
    float safeW = max(centerClip.w, 1e-3);
    float pxPerWorld = max(0.5 * vp.y * abs(uProjection[1][1]) / safeW, 1e-6);
    float layerScaleX = max(length(uLayerModel[0].xyz), 1e-6);
    float layerScaleY = max(length(uLayerModel[1].xyz), 1e-6);

    float padLocalX;
    float padLocalY;
    if (centerClip.w > 1e-4) {
        // Compute local-XY to screen-pixel scale via clip-space Jacobian so borders stay unclipped on tilted planes.
        vec4 dxClip = uViewProj * (uLayerModel * vec4(1.0, 0.0, 0.0, 0.0));
        vec4 dyClip = uViewProj * (uLayerModel * vec4(0.0, 1.0, 0.0, 0.0));
        vec2 dNdcDx = (dxClip.xy * centerClip.w - centerClip.xy * dxClip.w) / (safeW * safeW);
        vec2 dNdcDy = (dyClip.xy * centerClip.w - centerClip.xy * dyClip.w) / (safeW * safeW);
        float pxPerLocalX = length(dNdcDx * 0.5 * vp);
        float pxPerLocalY = length(dNdcDy * 0.5 * vp);
        float maxPadX = max(halfW * 4.0, (padPx * 4.0) / max(pxPerWorld * layerScaleX, 1e-6));
        float maxPadY = max(halfH * 4.0, (padPx * 4.0) / max(pxPerWorld * layerScaleY, 1e-6));
        padLocalX = min(padPx / max(pxPerLocalX, 1e-6), maxPadX);
        padLocalY = min(padPx / max(pxPerLocalY, 1e-6), maxPadY);
    } else {
        padLocalX = (padPx / pxPerWorld) / layerScaleX;
        padLocalY = (padPx / pxPerWorld) / layerScaleY;
    }

    vec2 localOffset = QUAD_CORNERS[gl_VertexID] * vec2(halfW + padLocalX, halfH + padLocalY);
    vec4 worldPos4 = uLayerModel * vec4(aCenterHalfW.xyz + vec3(localOffset, 0.0), 1.0);
    worldPos4.z += uLayerParams.y;

    vec3 worldN = uLayerNormalMat * vec3(0.0, 0.0, 1.0);
    float wnLenSq = dot(worldN, worldN);
    vec3 unitWorldN = wnLenSq > 1e-24 ? worldN * inversesqrt(wnLenSq) : vec3(0.0, 0.0, 1.0);

    vLocalPos = localOffset;
    vWorldPos = worldPos4.xyz;
    vWorldNormal = unitWorldN;
    vViewNormal = mat3(uView) * unitWorldN;
    vHalfSize = vec2(halfW, halfH);
    vCornerRadius = aSizeParams.y;
    vBorderWidthPx = borderPx;
    vHaloWidthPx = haloPx;
    vFillColor = unpackRgba8(aMeta.x);
    vBorderColor = unpackRgba8(aMeta.y);
    vHaloColor = unpackRgba8(aMeta.z);
    vFlags = flags;

    gl_Position = uViewProj * worldPos4;
}
