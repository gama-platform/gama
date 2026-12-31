#version 410 core

uniform uint uLayerSlot;

const uint POLY_CAP_ROUND   = 0u;
const uint POLY_CAP_FLAT    = 1u;
const uint POLY_CAP_SQUARE  = 2u;
const uint POLY_JOIN_ROUND  = 0u;

noperspective in vec2 vLocalPos;
flat in vec4 vSegParams;
flat in vec4 vJoinA;
flat in vec4 vJoinB;
flat in vec4 vJoinParams;
flat in uint vFlags;
flat in uint vPickId;

layout(location = 0) out uint oPickId;

void main() {
    uint localId = vPickId & 0x00FFFFFFu;
    if (localId == 0u || uLayerSlot == 0u) {
        discard;
    }

    float segLen = vSegParams.x;
    float halfW = vSegParams.y;
    uint cap = vFlags & 0x3u;
    uint join = (vFlags >> 2u) & 0x3u;
    bool hasPrev = (vFlags & 0x40u) != 0u;
    bool hasNext = (vFlags & 0x80u) != 0u;

    float x = vLocalPos.x;
    float y = vLocalPos.y;
    float sdf = abs(y) - halfW;
    float dxStart = max(-x, 0.0);
    float dxEnd = max(x - segLen, 0.0);

    if (!hasPrev) {
        if (cap == POLY_CAP_ROUND) {
            sdf = max(sdf, length(vec2(dxStart, y)) - halfW);
        } else if (cap == POLY_CAP_FLAT) {
            sdf = max(sdf, -x);
        } else if (cap == POLY_CAP_SQUARE) {
            sdf = max(sdf, -x - halfW);
        }
    } else if (join == POLY_JOIN_ROUND) {
        sdf = max(sdf, length(vec2(dxStart, y)) - halfW);
    } else {
        sdf = max(sdf, -dot(vLocalPos, vJoinA.xy) - 0.5);
        if (vJoinParams.z > 0.5) {
            sdf = max(sdf, dot(vLocalPos, vJoinA.zw) - vJoinParams.x);
        }
    }

    if (!hasNext) {
        if (cap == POLY_CAP_ROUND) {
            sdf = max(sdf, length(vec2(dxEnd, y)) - halfW);
        } else if (cap == POLY_CAP_FLAT) {
            sdf = max(sdf, x - segLen);
        } else if (cap == POLY_CAP_SQUARE) {
            sdf = max(sdf, x - segLen - halfW);
        }
    } else if (join == POLY_JOIN_ROUND) {
        sdf = max(sdf, length(vec2(dxEnd, y)) - halfW);
    } else {
        vec2 relB = vec2(x - segLen, y);
        sdf = max(sdf, -dot(relB, vJoinB.xy) - 0.5);
        if (vJoinParams.w > 0.5) {
            sdf = max(sdf, dot(relB, vJoinB.zw) - vJoinParams.y);
        }
    }

    if (sdf > 0.5) {
        discard;
    }
    oPickId = ((uLayerSlot & 0xFFu) << 24u) | localId;
}
