#version 410 core

// Shared vertex shader for OverlayPass solid fills, borders, rounded-rect panels, textured quads, and 3D pivot gizmos.
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 3) in vec2 aTexCoord;

uniform mat4 uViewProj;
uniform mat4 uModel;
uniform mat3 uViewNormalMat;
uniform int uMode; // 0 = solid color, 1 = rounded-rect SDF panel, 2 = textured quad, 3 = rounded-rect textured PiP, 4 = shaded 3D gizmo
uniform int uUseAtlas;
uniform vec4 uAtlasUvRect;
uniform vec2 uPanelSize;

out vec2 vUv;
out vec2 vPanelPos;
out vec3 vViewNormal;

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
        vViewNormal = vec3(0.0, 0.0, 1.0);
        gl_Position = uViewProj * (uModel * vec4(c * uPanelSize, 0.0, 1.0));
        return;
    }

    vec2 uv = aTexCoord;
    if (uMode == 2 && uUseAtlas != 0) {
        uv = uv * uAtlasUvRect.zw + uAtlasUvRect.xy;
    }
    vUv = uv;
    vPanelPos = vec2(0.0);
    vViewNormal = (uMode == 4) ? (uViewNormalMat * aNormal) : vec3(0.0, 0.0, 1.0);
    gl_Position = uViewProj * (uModel * vec4(aPos, 1.0));
}
