#version 410 core

#include "common_ubo.glsl"

uniform mat4 uLightViewProj;

#ifdef FIELD
// Zero-VBO height-field vertex pulling matching field.vert: glDrawArraysInstanced(GL_TRIANGLES, 0, 6, cols * rows).
uniform sampler2D uHeightTex;
uniform ivec2 uGridDims;
uniform vec2 uWorldSize;
uniform float uZScale;
uniform float uAbove;
uniform int uHasAbove;
uniform int uTriangulated;

const vec2 CELL_CORNERS[6] = vec2[6](
    vec2(0.0, 1.0),
    vec2(1.0, 1.0),
    vec2(1.0, 0.0),
    vec2(0.0, 1.0),
    vec2(1.0, 0.0),
    vec2(0.0, 0.0)
);

bool isInvalidHeight(float h) {
    return isnan(h) || (uHasAbove != 0 && h < uAbove);
}

float fetchHeightClamped(int cx, int cy) {
    ivec2 coord = clamp(ivec2(cx, cy), ivec2(0, 0), uGridDims - ivec2(1, 1));
    return texelFetch(uHeightTex, coord, 0).r;
}
#else
layout(location = 0) in vec3 aPos;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec2 aTexCoord;

#ifdef INSTANCED
layout(location = 5) in vec4 iModelRow0;
layout(location = 6) in vec4 iModelRow1;
layout(location = 7) in vec4 iModelRow2;
layout(location = 8) in uvec4 iColorHalo;
layout(location = 9) in vec4 iUvRect;
uniform int uApplyAtlasUvRect;
#endif

uniform int uUseAtlas;
uniform vec4 uAtlasUvRect;
#endif

out vec2 vTexCoord;
out float vAlpha;

void main() {
#ifdef FIELD
    if (uGridDims.x <= 0 || uGridDims.y <= 0) {
        vTexCoord = vec2(0.0);
        vAlpha = 0.0;
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    int col = gl_InstanceID % uGridDims.x;
    int row = gl_InstanceID / uGridDims.x;
    vec2 corner = CELL_CORNERS[gl_VertexID];
    int dx = int(corner.x);
    int dy = int(corner.y);

    float h;
    if (uTriangulated != 0) {
        float h00 = fetchHeightClamped(col, row);
        float h10 = fetchHeightClamped(col + 1, row);
        float h01 = fetchHeightClamped(col, row + 1);
        float h11 = fetchHeightClamped(col + 1, row + 1);
        if (isInvalidHeight(h00) || isInvalidHeight(h10) || isInvalidHeight(h01) || isInvalidHeight(h11)) {
            vTexCoord = vec2(0.0);
            vAlpha = 0.0;
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            return;
        }
        h = fetchHeightClamped(col + dx, row + dy);
    } else {
        h = texelFetch(uHeightTex, ivec2(col, row), 0).r;
        if (isInvalidHeight(h)) {
            vTexCoord = vec2(0.0);
            vAlpha = 0.0;
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            return;
        }
    }

    vec3 localPos = vec3(
        (float(col) + corner.x) * (uWorldSize.x / float(uGridDims.x)),
        -(float(row) + corner.y) * (uWorldSize.y / float(uGridDims.y)),
        h * uZScale
    );
    vTexCoord = vec2(0.0);
    vAlpha = 1.0;
#elif defined(INSTANCED)
    if ((iColorHalo.w & FLAG_CAST_SHADOW) == 0u) {
        vTexCoord = vec2(0.0);
        vAlpha = 0.0;
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec4 p4 = vec4(aPos, 1.0);
    vec3 localPos = vec3(
        dot(iModelRow0, p4),
        dot(iModelRow1, p4),
        dot(iModelRow2, p4)
    );

    vec2 uv = aTexCoord * iUvRect.zw + iUvRect.xy;
    if (uUseAtlas != 0 && uApplyAtlasUvRect != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
    vTexCoord = uv;
    vAlpha = aColor.a * unpackRgba8(iColorHalo.x).a;
#else
    vec3 localPos = aPos;
    vec2 uv = aTexCoord;
    if (uUseAtlas != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
    vTexCoord = uv;
    vAlpha = aColor.a;
#endif

    vec4 worldPos4 = uLayerModel * vec4(localPos, 1.0);
    worldPos4.z += uLayerParams.y;
    gl_Position = uLightViewProj * worldPos4;
}
