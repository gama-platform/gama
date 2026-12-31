#version 410 core

uniform sampler2D uJfaTex;      // unit 0: JFA ping-pong buffer (or resolved outline in mode 3)
uniform sampler2D uHaloMaskTex; // unit 1: resolved MRT halo-mask attachment (rgb=color, a=widthPx/32)

uniform int uMode;              // 0 = seed init, 1 = JFA flood step, 2 = resolve to RGBA16F, 3 = composite
uniform int uStep;
uniform vec2 uTexelSize;
uniform vec2 uTexSize;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

ivec2 uvToTexel(vec2 uv) {
    ivec2 maxCoord = max(ivec2(uTexSize) - ivec2(1), ivec2(0));
    return clamp(ivec2(uv * uTexSize), ivec2(0), maxCoord);
}

void main() {
    if (uMode == 0) {
        // Use texelFetch so bilinear filtering on resolvedHaloMaskTex never fabricates fringe seeds.
        ivec2 maxCoord = max(ivec2(uTexSize) - ivec2(1), ivec2(0));
        ivec2 selfCoord = clamp(ivec2(gl_FragCoord.xy), ivec2(0), maxCoord);
        vec4 mask = texelFetch(uHaloMaskTex, selfCoord, 0);
        if (mask.a > 0.001) {
            oColor = vec4(vUv, mask.a * 32.0, 1.0);
        } else {
            oColor = vec4(-1.0, -1.0, 0.0, 0.0);
        }
        return;
    }

    if (uMode == 1) {
        float bestDistSq = 1e30;
        vec4 bestSeed = vec4(-1.0, -1.0, 0.0, 0.0);
        float stepF = float(uStep);

        for (int dy = -1; dy <= 1; ++dy) {
            for (int dx = -1; dx <= 1; ++dx) {
                vec2 sampleUv = vUv + vec2(float(dx), float(dy)) * stepF * uTexelSize;
                if (sampleUv.x < 0.0 || sampleUv.x > 1.0 || sampleUv.y < 0.0 || sampleUv.y > 1.0) {
                    continue;
                }
                vec4 cand = texture(uJfaTex, sampleUv);
                if (cand.w > 0.5) {
                    vec2 diffPx = (vUv - cand.xy) * uTexSize;
                    float distSq = dot(diffPx, diffPx);
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        bestSeed = cand;
                    }
                }
            }
        }
        oColor = bestSeed;
        return;
    }

    if (uMode == 2) {
        // Strictly exterior outline: never overwrite haloed/selected object interiors.
        ivec2 maxCoord = max(ivec2(uTexSize) - ivec2(1), ivec2(0));
        ivec2 selfCoord = clamp(ivec2(gl_FragCoord.xy), ivec2(0), maxCoord);
        vec4 selfMask = texelFetch(uHaloMaskTex, selfCoord, 0);
        if (selfMask.a > 0.001) {
            oColor = vec4(0.0);
            return;
        }
        vec4 nearest = texture(uJfaTex, vUv);
        if (nearest.w < 0.5) {
            oColor = vec4(0.0);
            return;
        }
        vec4 seedMask = texelFetch(uHaloMaskTex, uvToTexel(nearest.xy), 0);
        if (seedMask.a <= 0.001) {
            oColor = vec4(0.0);
            return;
        }
        float distPx = length((vUv - nearest.xy) * uTexSize);
        float widthPx = max(seedMask.a * 32.0, nearest.z);
        float alpha = 1.0 - smoothstep(max(widthPx - 1.0, 0.0), widthPx + 0.5, distPx);
        if (alpha <= 0.005) {
            oColor = vec4(0.0);
            return;
        }
        oColor = vec4(seedMask.rgb, alpha);
        return;
    }

    // Mode 3: composite pre-resolved outline onto resolvedFbo attachment 0 without sampling resolvedHaloMaskTex.
    vec4 outline = texture(uJfaTex, vUv);
    if (outline.a <= 0.005) {
        discard;
    }
    oColor = outline;
}
