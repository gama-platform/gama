#version 410 core

// Zero-VBO projective keystone quad matching GAMA corner indexing: 0=BL, 1=TL, 2=TR, 3=BR.
uniform vec2 uCornersNdc[4];
uniform vec3 uUvQ[4]; // (u * q, v * q, q)

const int INDICES[6] = int[6](0, 1, 2, 0, 2, 3);

out vec3 vUvQ;

void main() {
    int idx = INDICES[gl_VertexID];
    vUvQ = uUvQ[idx];
    gl_Position = vec4(uCornersNdc[idx], 0.0, 1.0);
}
