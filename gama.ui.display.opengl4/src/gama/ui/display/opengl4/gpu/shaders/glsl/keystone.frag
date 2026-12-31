#version 410 core

uniform sampler2D uSourceTex;

in vec3 vUvQ;
layout(location = 0) out vec4 oColor;

void main() {
    vec2 uv = vUvQ.xy / max(vUvQ.z, 1e-6);
    oColor = vec4(texture(uSourceTex, uv).rgb, 1.0);
}
