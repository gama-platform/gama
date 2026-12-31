#version 410 core

uniform uint uLayerSlot;

const uint SDF_FLAG_FILLED = 1u << 24u;
const uint SDF_FLAG_BORDER = 1u << 25u;
const uint SDF_FLAG_CIRCLE = 1u << 29u;

in vec2 vLocalPos;
flat in vec2 vHalfSize;
flat in float vCornerRadius;
flat in float vBorderWidthPx;
flat in uint vFlags;
flat in uint vPickId;

layout(location = 0) out uint oPickId;

void main() {
    uint localId = vPickId & 0x00FFFFFFu;
    if (localId == 0u || uLayerSlot == 0u) {
        discard;
    }

    float d;
    bool isEllipse = (vCornerRadius < 0.0) || ((vFlags & SDF_FLAG_CIRCLE) != 0u);
    if (isEllipse) {
        vec2 ab = max(vHalfSize, vec2(1e-6));
        if (abs(ab.x - ab.y) <= 1e-5 * max(ab.x, ab.y)) {
            d = length(vLocalPos) - ab.x;
        } else {
            vec2 pa = vLocalPos / ab;
            float k0 = length(pa);
            if (k0 < 1e-6) {
                d = -min(ab.x, ab.y);
            } else {
                float k1 = length(pa / ab);
                d = k0 * (k0 - 1.0) / max(k1, 1e-6);
            }
        }
    } else {
        float r = clamp(vCornerRadius, 0.0, min(vHalfSize.x, vHalfSize.y));
        vec2 q = abs(vLocalPos) - (vHalfSize - vec2(r));
        d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }

    float pxSize = max(length(vec2(dFdx(d), dFdy(d))), 1e-6);
    bool hasFill = (vFlags & SDF_FLAG_FILLED) != 0u;
    bool hasBorder = ((vFlags & SDF_FLAG_BORDER) != 0u) && (vBorderWidthPx > 0.0);
    float halfBorder = 0.5 * vBorderWidthPx * pxSize;

    bool hitFill = hasFill && d <= 0.5 * pxSize;
    bool hitBorder = hasBorder && abs(d) <= halfBorder + 0.5 * pxSize;
    if (!hitFill && !hitBorder) {
        discard;
    }
    oPickId = ((uLayerSlot & 0xFFu) << 24u) | localId;
}
