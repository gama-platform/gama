#version 410 core

#include "common_ubo.glsl"

// Zero-VBO height-field vertex pulling: glDrawArraysInstanced(GL_TRIANGLES, 0, 6, cols * rows).
uniform sampler2D uHeightTex;
uniform int uCols;
uniform int uRows;
uniform vec2 uWorldSize;
uniform float uZScale;
uniform float uAbove;
uniform int uHasAbove;
uniform int uTriangulated;

// CCW +Z outward winding in GL Y-negated coordinates (row index increases toward -Y).
// Diagonal connects (0, 1) to (1, 0), matching MeshDrawer.fillBuffersWithTriangles.
const vec2 CELL_CORNERS[6] = vec2[6](
    vec2(0.0, 1.0),
    vec2(1.0, 1.0),
    vec2(1.0, 0.0),
    vec2(0.0, 1.0),
    vec2(1.0, 0.0),
    vec2(0.0, 0.0)
);

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vViewNormal;
out vec2 vCellUV;
out vec2 vWorldUV;
out vec2 vColorUV;
out float vElevation;
flat out ivec2 vCellCoord;

bool isInvalidHeight(float h) {
    return isnan(h) || (uHasAbove != 0 && h < uAbove);
}

float fetchHeightClamped(int cx, int cy) {
    ivec2 coord = clamp(ivec2(cx, cy), ivec2(0, 0), ivec2(uCols - 1, uRows - 1));
    return texelFetch(uHeightTex, coord, 0).r;
}

float fetchValidNeighbor(int cx, int cy, out bool valid) {
    if (cx < 0 || cx >= uCols || cy < 0 || cy >= uRows) {
        valid = false;
        return 0.0;
    }
    float h = texelFetch(uHeightTex, ivec2(cx, cy), 0).r;
    valid = !isInvalidHeight(h);
    return h;
}

void collapseVertex() {
    vWorldPos = vec3(0.0);
    vWorldNormal = vec3(0.0, 0.0, 1.0);
    vViewNormal = vec3(0.0, 0.0, 1.0);
    vCellUV = vec2(0.0);
    vWorldUV = vec2(0.0);
    vColorUV = vec2(0.0);
    vElevation = 0.0;
    vCellCoord = ivec2(0, 0);
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

void main() {
    if (uCols <= 0 || uRows <= 0) {
        collapseVertex();
        return;
    }

    int col = gl_InstanceID % uCols;
    int row = gl_InstanceID / uCols;
    vec2 corner = CELL_CORNERS[gl_VertexID];
    int dx = int(corner.x);
    int dy = int(corner.y);

    float cellW = max(uWorldSize.x / float(uCols), 1e-6);
    float cellH = max(uWorldSize.y / float(uRows), 1e-6);
    vec2 gridSizeF = vec2(float(uCols), float(uRows));

    float h;
    vec3 localNormal;
    vec2 colorUv;

    if (uTriangulated != 0) {
        // Collapse the entire cell quad if any of its 4 corners is no_data or below uAbove.
        float h00 = fetchHeightClamped(col, row);
        float h10 = fetchHeightClamped(col + 1, row);
        float h01 = fetchHeightClamped(col, row + 1);
        float h11 = fetchHeightClamped(col + 1, row + 1);
        if (isInvalidHeight(h00) || isInvalidHeight(h10) || isInvalidHeight(h01) || isInvalidHeight(h11)) {
            collapseVertex();
            return;
        }

        ivec2 sampleCoord = clamp(ivec2(col + dx, row + dy), ivec2(0, 0), ivec2(uCols - 1, uRows - 1));
        h = texelFetch(uHeightTex, sampleCoord, 0).r;

        // Hole-aware central/one-sided differences in Y-negated GL space:
        // dP/dc = (cellW, 0, dh/dc * zScale), dP/dr = (0, -cellH, dh/dr * zScale).
        // (dP/dr) x (dP/dc) points +Z upward: ((hL - hR) / dxSpan / cellW, (hD - hU) / dySpan / cellH, 1).
        bool hasL, hasR, hasU, hasD;
        float hL = fetchValidNeighbor(sampleCoord.x - 1, sampleCoord.y, hasL);
        float hR = fetchValidNeighbor(sampleCoord.x + 1, sampleCoord.y, hasR);
        float hU = fetchValidNeighbor(sampleCoord.x, sampleCoord.y - 1, hasU);
        float hD = fetchValidNeighbor(sampleCoord.x, sampleCoord.y + 1, hasD);

        float dxSpan = (hasL ? 1.0 : 0.0) + (hasR ? 1.0 : 0.0);
        float dySpan = (hasU ? 1.0 : 0.0) + (hasD ? 1.0 : 0.0);
        float nx = dxSpan > 0.0 ? ((hasL ? hL : h) - (hasR ? hR : h)) * uZScale / (dxSpan * cellW) : 0.0;
        float ny = dySpan > 0.0 ? ((hasD ? hD : h) - (hasU ? hU : h)) * uZScale / (dySpan * cellH) : 0.0;
        localNormal = normalize(vec3(nx, ny, 1.0));
        colorUv = (vec2(sampleCoord) + 0.5) / gridSizeF;
    } else {
        h = texelFetch(uHeightTex, ivec2(col, row), 0).r;
        if (isInvalidHeight(h)) {
            collapseVertex();
            return;
        }
        localNormal = vec3(0.0, 0.0, 1.0);
        colorUv = (vec2(col, row) + 0.5) / gridSizeF;
    }

    vec3 localPos = vec3(
        (float(col) + corner.x) * (uWorldSize.x / float(uCols)),
        -(float(row) + corner.y) * (uWorldSize.y / float(uRows)),
        h * uZScale
    );

    vec4 worldPos4 = uLayerModel * vec4(localPos, 1.0);
    worldPos4.z += uLayerParams.y;
    vWorldPos = worldPos4.xyz;

    vec3 worldN = uLayerNormalMat * localNormal;
    float wnLenSq = dot(worldN, worldN);
    vWorldNormal = wnLenSq > 1e-24 ? worldN * inversesqrt(wnLenSq) : vec3(0.0, 0.0, 1.0);
    vViewNormal = mat3(uView) * vWorldNormal;

    vCellUV = corner;
    vWorldUV = (vec2(float(col), float(row)) + corner) / gridSizeF;
    vColorUV = colorUv;
    vElevation = h;
    vCellCoord = ivec2(col, row);

    gl_Position = uViewProj * worldPos4;
}
