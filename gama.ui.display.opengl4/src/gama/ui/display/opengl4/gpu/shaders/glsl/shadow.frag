#version 410 core

#include "common_ubo.glsl"

uniform sampler2D uTexture;
uniform sampler2DArray uAtlasTexture;
uniform int uUseTexture;
uniform int uUseAtlas;
uniform float uAtlasLayer;

in vec2 vTexCoord;
in float vAlpha;

void main() {
    if (uUseTexture != 0) {
        vec4 texel = uUseAtlas != 0
            ? texture(uAtlasTexture, vec3(vTexCoord, uAtlasLayer))
            : texture(uTexture, vTexCoord);
        if (texel.a * vAlpha * uTintParams.a * uLayerParams.x <= 0.5) {
            discard;
        }
    }
}
