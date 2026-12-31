#version 410 core

#include "common_ubo.glsl"

// Per-glyph instance attributes (stride = 72 bytes = 18 floats/uints, divisor = 1).
// For TEXT_FLAG_BILLBOARD, aPosFlags.xyz holds the world anchor while aAxisXHaloW.z / aAxisYReserved.z carry the
// glyph's logical-pixel offset from that anchor so camera orbits stay aligned and crisp at 1:1 logical pixels.
layout(location = 0) in vec4 aPosFlags;      // (bl.x, bl.y, bl.z, uintBitsToFloat(flagsAndPickId))
layout(location = 1) in vec4 aAxisXHaloW;    // (axisX.x, axisX.y, axisX.z_or_offX, haloWidthPx)
layout(location = 2) in vec4 aAxisYReserved; // (axisY.x, axisY.y, axisY.z_or_offY, reserved)
layout(location = 3) in vec4 aUvRect;        // (u0, v0, uW, vH)
layout(location = 4) in uvec2 aColors;       // (rgba8, haloRgba8)

const uint TEXT_FLAG_BILLBOARD    = 1u << 24u;
const uint TEXT_FLAG_ADAPTIVE     = 1u << 25u;
const uint TEXT_FLAG_SCREEN_SPACE = 1u << 26u;
const uint TEXT_FLAG_HAS_HALO     = 1u << 27u;

const vec2 QUAD_CORNERS[6] = vec2[6](
    vec2(0.0, 0.0),
    vec2(1.0, 0.0),
    vec2(1.0, 1.0),
    vec2(0.0, 0.0),
    vec2(1.0, 1.0),
    vec2(0.0, 1.0)
);

out vec2 vUv;
flat out vec4 vColor;
flat out vec4 vHaloColor;
flat out float vHaloWidthPx;
flat out uint vFlags;

void main() {
    vec2 c = QUAD_CORNERS[gl_VertexID];
    uint flags = floatBitsToUint(aPosFlags.w);

    // Atlas rows are uploaded top-down (row 0 = glyph top = v0), so bottom corners (c.y=0) sample v0 + vH.
    vUv = vec2(aUvRect.x + c.x * aUvRect.z, aUvRect.y + (1.0 - c.y) * aUvRect.w);
    vColor = unpackRgba8(aColors.x);
    vHaloColor = unpackRgba8(aColors.y);
    vHaloWidthPx = ((flags & TEXT_FLAG_HAS_HALO) != 0u) ? max(aAxisXHaloW.w, 0.0) : 0.0;
    vFlags = flags;

    if ((flags & TEXT_FLAG_SCREEN_SPACE) != 0u) {
        // Screen-space coordinates are top-down logical pixels; axisY points upward (negative Y).
        vec2 logicalVp = max(uViewportDpi.zw, vec2(1.0));
        vec2 logicalPos = aPosFlags.xy + c.x * aAxisXHaloW.xy + c.y * aAxisYReserved.xy;
        vec2 ndc = vec2(logicalPos.x / logicalVp.x * 2.0 - 1.0, 1.0 - logicalPos.y / logicalVp.y * 2.0);
        gl_Position = vec4(ndc, 0.0, 1.0);
    } else if ((flags & TEXT_FLAG_BILLBOARD) != 0u) {
        vec4 anchorWorld4 = uLayerModel * vec4(aPosFlags.xyz, 1.0);
        anchorWorld4.z += uLayerParams.y;
        vec4 anchorClip = uViewProj * anchorWorld4;
        if (anchorClip.w <= 1e-5) {
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            return;
        }
        vec2 logicalVp = max(uViewportDpi.zw, vec2(1.0));
        vec2 anchorPx = (anchorClip.xy / anchorClip.w * 0.5 + 0.5) * logicalVp;
        vec2 glyphPx = anchorPx + vec2(aAxisXHaloW.z, aAxisYReserved.z)
            + c.x * aAxisXHaloW.xy + c.y * aAxisYReserved.xy;
        vec2 ndc = (glyphPx / logicalVp) * 2.0 - 1.0;
        gl_Position = vec4(ndc * anchorClip.w, anchorClip.z, anchorClip.w);
    } else {
        vec3 localPos = aPosFlags.xyz + c.x * aAxisXHaloW.xyz + c.y * aAxisYReserved.xyz;
        vec4 worldPos4 = uLayerModel * vec4(localPos, 1.0);
        worldPos4.z += uLayerParams.y;
        gl_Position = uViewProj * worldPos4;
    }
}
