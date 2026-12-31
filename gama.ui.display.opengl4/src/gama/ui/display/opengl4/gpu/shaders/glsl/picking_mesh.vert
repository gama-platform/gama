#version 410 core

#include "common_ubo.glsl"

layout(location = 0) in vec3 aPos;

#ifdef INSTANCED
layout(location = 5) in vec4 iModelRow0;
layout(location = 6) in vec4 iModelRow1;
layout(location = 7) in vec4 iModelRow2;
layout(location = 8) in uvec4 iColorHalo;
#elif defined(HAS_PICK_IDS)
layout(location = 4) in uint aPickId;
#endif

uniform mat4 uPickViewProj;

#ifndef USE_UNIFORM_PICK_ID
flat out uint vPickId;
#endif

void main() {
    vec3 localPos;
#ifdef INSTANCED
    vec4 p4 = vec4(aPos, 1.0);
    localPos = vec3(
        dot(iModelRow0, p4),
        dot(iModelRow1, p4),
        dot(iModelRow2, p4)
    );
    vPickId = iColorHalo.w & 0x00FFFFFFu;
#else
    localPos = aPos;
#ifdef HAS_PICK_IDS
    vPickId = aPickId & 0x00FFFFFFu;
#endif
#endif

    vec4 worldPos4 = uLayerModel * vec4(localPos, 1.0);
    worldPos4.z += uLayerParams.y;
    gl_Position = uPickViewProj * worldPos4;
}
