#version 410 core

uniform sampler2D uTexture;
uniform sampler2DArray uAtlasTexture;

uniform int uMode; // 0 = solid color, 1 = rounded-rect SDF panel, 2 = textured quad, 3 = rounded-rect textured PiP, 4 = shaded 3D gizmo
uniform int uUseAtlas;
uniform float uAtlasLayer;
uniform vec4 uColor;
uniform vec4 uBorderColor;
uniform vec2 uPanelSize;
uniform float uCornerRadius;
uniform float uBorderWidthPx;

in vec2 vUv;
in vec2 vPanelPos;
in vec3 vViewNormal;

layout(location = 0) out vec4 oColor;

void main() {
    if (uMode == 0) {
        if (uColor.a <= 0.004) {
            discard;
        }
        oColor = uColor;
        return;
    }

    if (uMode == 4) {
        if (uColor.a <= 0.004) {
            discard;
        }
        float nLenSq = dot(vViewNormal, vViewNormal);
        vec3 n = nLenSq > 1e-6 ? vViewNormal * inversesqrt(nLenSq) : vec3(0.0, 0.0, 1.0);
        vec3 l = normalize(vec3(0.36, 0.52, 0.77));
        float ndl = max(dot(n, l), 0.0);
        float shade = 0.68 + 0.38 * ndl;
        float spec = pow(max(dot(n, normalize(l + vec3(0.0, 0.0, 1.0))), 0.0), 22.0) * 0.14;
        oColor = vec4(clamp(uColor.rgb * shade + vec3(spec), 0.0, 1.0), uColor.a);
        return;
    }

    if (uMode == 1 || uMode == 3) {
        vec2 halfSize = max(uPanelSize * 0.5, vec2(0.5));
        float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));
        vec2 q = abs(vPanelPos) - (halfSize - vec2(r));
        float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;

        float pxSize = max(length(vec2(dFdx(d), dFdy(d))), 1e-6);
        float halfPx = 0.5 * pxSize;

        float fillCov = uColor.a > 0.0 ? (1.0 - smoothstep(-halfPx, halfPx, d)) : 0.0;
        float borderCov = 0.0;
        if (uBorderColor.a > 0.0 && uBorderWidthPx > 0.0) {
            float halfBorder = 0.5 * uBorderWidthPx * pxSize;
            borderCov = 1.0 - smoothstep(-halfPx, halfPx, abs(d + halfBorder) - halfBorder);
        }

        vec3 fillRgb = (uMode == 3)
            ? texture(uTexture, vec2(vUv.x, 1.0 - vUv.y)).rgb
            : uColor.rgb;
        float fa = uColor.a * fillCov;
        float ba = uBorderColor.a * borderCov;
        float outA = ba + fa * (1.0 - ba);
        if (outA <= 0.004) {
            discard;
        }
        vec3 outRgb = (uBorderColor.rgb * ba + fillRgb * fa * (1.0 - ba)) / max(outA, 1e-6);
        oColor = vec4(outRgb, outA);
        return;
    }

    vec4 texel = uUseAtlas != 0
        ? texture(uAtlasTexture, vec3(vUv, uAtlasLayer))
        : texture(uTexture, vUv);
    vec4 outColor = texel * uColor;
    if (outColor.a <= 0.004) {
        discard;
    }
    oColor = outColor;
}
