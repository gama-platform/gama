#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aNormal;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec2 aTexCoord;

#ifdef INSTANCED
layout(location = 5) in vec4 iModelRow0;
layout(location = 6) in vec4 iModelRow1;
layout(location = 7) in vec4 iModelRow2;
layout(location = 8) in uvec4 iColorHalo;
layout(location = 9) in vec4 iUvRect;
uniform int uApplyAtlasUvRect;
#else
uniform int uBatchFlags;
#endif

uniform int uUseAtlas;
uniform vec4 uAtlasUvRect;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vViewNormal;
out vec4 vColor;
out vec2 vTexCoord;
flat out uint vFlags;
out vec4 vHaloColor;
out float vHaloWidth;
out float vGlow;

void main() {
    vec3 localPos;
    vec3 localNormal;
    vec2 uv;

#ifdef INSTANCED
    vec4 p4 = vec4(aPos, 1.0);
    // Matches LayerBuilder.addInstance row-major 3x4 affine layout.
    localPos = vec3(
        dot(iModelRow0, p4),
        dot(iModelRow1, p4),
        dot(iModelRow2, p4)
    );

    mat3 instMat = mat3(
        vec3(iModelRow0.x, iModelRow1.x, iModelRow2.x),
        vec3(iModelRow0.y, iModelRow1.y, iModelRow2.y),
        vec3(iModelRow0.z, iModelRow1.z, iModelRow2.z)
    );
    // Cofactor transpose matches inverse-transpose for non-uniform scale and reflections without dividing by tiny det.
    vec3 c0 = cross(instMat[1], instMat[2]);
    vec3 c1 = cross(instMat[2], instMat[0]);
    vec3 c2 = cross(instMat[0], instMat[1]);
    float detSign = dot(instMat[0], c0) < 0.0 ? -1.0 : 1.0;
    vec3 adjN = mat3(c0, c1, c2) * aNormal.xyz;
    float adjLenSq = dot(adjN, adjN);
    localNormal = adjLenSq > 1e-24 ? (adjN * (detSign * inversesqrt(adjLenSq))) : (instMat * aNormal.xyz);

    vColor = aColor * unpackRgba8(iColorHalo.x);
    vHaloColor = unpackRgba8(iColorHalo.y);
    vec2 haloGlow = unpackHalf2(iColorHalo.z);
    vHaloWidth = haloGlow.x;
    vGlow = haloGlow.y;
    vFlags = iColorHalo.w;

    uv = aTexCoord * iUvRect.zw + iUvRect.xy;
    if (uUseAtlas != 0 && uApplyAtlasUvRect != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
#else
    localPos = aPos;
    localNormal = aNormal.xyz;
    vColor = aColor;
    vHaloColor = vec4(0.0);
    vHaloWidth = 0.0;
    vGlow = 0.0;
    vFlags = uint(uBatchFlags);

    uv = aTexCoord;
    if (uUseAtlas != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
#endif

    vec4 worldPos4 = uLayerModel * vec4(localPos, 1.0);
    worldPos4.z += uLayerParams.y;
    vWorldPos = worldPos4.xyz;

    vec3 worldN = uLayerNormalMat * localNormal;
    float wnLenSq = dot(worldN, worldN);
    vWorldNormal = wnLenSq > 1e-24 ? worldN * inversesqrt(wnLenSq) : vec3(0.0, 0.0, 1.0);
    vViewNormal = mat3(uView) * vWorldNormal;
    vTexCoord = uv;

    gl_Position = uViewProj * worldPos4;
}
