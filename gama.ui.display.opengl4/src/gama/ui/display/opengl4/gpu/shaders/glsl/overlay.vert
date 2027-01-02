#version 410 core

// Shared vertex shader for OverlayPass solid fills, borders, rounded-rect panels, and textured screen-space quads.
layout(location = 0) in vec3 aPos;
layout(location = 3) in vec2 aTexCoord;

uniform mat4 uViewProj;
uniform mat4 uModel;
uniform int uMode; // 0 = solid color, 1 = rounded-rect SDF panel, 2 = textured quad, 3 = rounded-rect textured PiP
uniform int uUseAtlas;
uniform vec4 uAtlasUvRect;
uniform vec2 uPanelSize;

out vec2 vUv;
out vec2 vPanelPos;

const vec2 PANEL_CORNERS[6] = vec2[6](
    vec2(0.0, 0.0),
    vec2(1.0, 0.0),
    vec2(1.0, 1.0),
    vec2(0.0, 0.0),
    vec2(1.0, 1.0),
    vec2(0.0, 1.0)
);

void main() {
    if (uMode == 1 || uMode == 3) {
        // Vertex-pulled unit quad [0, 1]^2 for analytic rounded-rect panels (zero VBO needed).
        vec2 c = PANEL_CORNERS[gl_VertexID];
        vPanelPos = (c - 0.5) * uPanelSize;
        vUv = c;
        gl_Position = uViewProj * (uModel * vec4(c * uPanelSize, 0.0, 1.0));
        return;
    }

    vec2 uv = aTexCoord;
    if (uMode == 2 && uUseAtlas != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
    vUv = uv;
    vPanelPos = vec2(0.0);
    gl_Position = uViewProj * (uModel * vec4(aPos, 1.0));
}
