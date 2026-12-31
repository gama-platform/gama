#version 410 core

uniform uint uLayerSlot;
uniform uint uUniformPickId;

#ifndef USE_UNIFORM_PICK_ID
flat in uint vPickId;
#endif

layout(location = 0) out uint oPickId;

void main() {
#ifdef USE_UNIFORM_PICK_ID
    uint localId = uUniformPickId & 0x00FFFFFFu;
#else
    uint localId = vPickId & 0x00FFFFFFu;
#endif
    if (localId == 0u || uLayerSlot == 0u) {
        discard;
    }
    oPickId = ((uLayerSlot & 0xFFu) << 24u) | localId;
}
