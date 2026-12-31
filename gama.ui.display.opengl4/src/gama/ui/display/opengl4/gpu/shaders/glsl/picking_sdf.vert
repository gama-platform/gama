#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec4 aCenterHalfW;
layout(location = 1) in vec4 aSizeParams;
layout(location = 2) in uvec4 aMeta;

uniform mat4 uPickViewProj;
uniform float uPickProj11;

const uint SDF_FLAG_BORDER = 1u << 25u;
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
flat out vec2 vHalfSize;
flat out float vCornerRadius;
flat out float vBorderWidthPx;
flat out uint vFlags;
flat out uint vPickId;

void main() {
    uint flags = aMeta.w;
    uint pickId = flags & 0x00FFFFFFu;
    float halfW = max(aCenterHalfW.w, 0.0);
    float halfH = max(aSizeParams.x, 0.0);
    float dpiScale = max(uEffectParams.w, 1.0);
    float borderPx = ((flags & SDF_FLAG_BORDER) != 0u) ? max(aSizeParams.z, 0.0) * dpiScale : 0.0;
    float padPx = borderPx + AA_PAD_PX;

    if (pickId == 0u || (halfW <= 0.0 && halfH <= 0.0 && borderPx <= 0.0)) {
        vLocalPos = vec2(0.0);
        vHalfSize = vec2(0.0);
        vCornerRadius = 0.0;
        vBorderWidthPx = 0.0;
        vFlags = 0u;
        vPickId = 0u;
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec4 centerWorld4 = uLayerModel * vec4(aCenterHalfW.xyz, 1.0);
    centerWorld4.z += uLayerParams.y;
    vec4 centerClip = uPickViewProj * centerWorld4;

    vec2 vp = max(uViewportDpi.xy, vec2(1.0));
    float safeW = max(centerClip.w, 1e-3);
    float pxPerWorld = max(0.5 * vp.y * abs(uPickProj11) / safeW, 1e-6);
    float layerScaleX = max(length(uLayerModel[0].xyz), 1e-6);
    float layerScaleY = max(length(uLayerModel[1].xyz), 1e-6);

    float padLocalX;
    float padLocalY;
    if (centerClip.w > 1e-4) {
        vec4 dxClip = uPickViewProj * (uLayerModel * vec4(1.0, 0.0, 0.0, 0.0));
        vec4 dyClip = uPickViewProj * (uLayerModel * vec4(0.0, 1.0, 0.0, 0.0));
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

    vLocalPos = localOffset;
    vHalfSize = vec2(halfW, halfH);
    vCornerRadius = aSizeParams.y;
    vBorderWidthPx = borderPx;
    vFlags = flags;
    vPickId = pickId;

    gl_Position = uPickViewProj * worldPos4;
}
