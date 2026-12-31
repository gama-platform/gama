#version 410 core

// Zero-VBO fullscreen triangle covering [-1, 1]^2 with vUv in [0, 1]^2.
out vec2 vUv;

void main() {
    float x = (gl_VertexID == 1) ? 3.0 : -1.0;
    float y = (gl_VertexID == 2) ? 3.0 : -1.0;
    vUv = vec2(x, y) * 0.5 + 0.5;
    gl_Position = vec4(x, y, 0.0, 1.0);
}
