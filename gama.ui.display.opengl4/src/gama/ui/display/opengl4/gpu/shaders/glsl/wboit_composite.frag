#version 410 core

uniform sampler2D uWboitAccum;  // unit 0: RGBA16F weighted color accumulation buffer
uniform sampler2D uWboitReveal; // unit 1: R8 revealage product buffer

in vec2 vUv;
layout(location = 0) out vec4 oColor;

void main() {
    float reveal = texture(uWboitReveal, vUv).r;
    if (reveal >= 0.9999) {
        discard;
    }

    vec4 accum = texture(uWboitAccum, vUv);
    if (accum.a <= 1e-5 || isnan(accum.a)) {
        discard;
    }

    vec3 avg;
    if (isinf(accum.a) || any(isinf(accum.rgb)) || any(isnan(accum.rgb))) {
        // Recover saturated hue gracefully if extreme overdraw hits RGBA16F max (65504) instead of discarding.
        vec3 safeRgb = vec3(
            isnan(accum.r) ? 0.0 : (isinf(accum.r) ? 65504.0 : accum.r),
            isnan(accum.g) ? 0.0 : (isinf(accum.g) ? 65504.0 : accum.g),
            isnan(accum.b) ? 0.0 : (isinf(accum.b) ? 65504.0 : accum.b)
        );
        float safeA = isinf(accum.a) ? max(max(max(safeRgb.r, safeRgb.g), safeRgb.b), 65504.0) : max(accum.a, 1e-5);
        avg = clamp(safeRgb / safeA, 0.0, 1.0);
    } else {
        avg = accum.rgb / max(accum.a, 1e-5);
    }
    oColor = vec4(avg, 1.0 - clamp(reveal, 0.0, 1.0));
}
