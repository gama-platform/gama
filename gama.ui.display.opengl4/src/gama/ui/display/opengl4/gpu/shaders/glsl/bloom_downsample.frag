#version 410 core

uniform sampler2D uSourceTex;   // unit 0: resolvedColorTex (prefilter) or previous bloom mip
uniform sampler2D uHaloMaskTex; // unit 1: resolvedHaloMaskTex (prefilter) or dummy texture

uniform vec2 uTexelSize;        // 1.0 / source dimensions
uniform int uIsPrefilter;
uniform float uBloomIntensity;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

vec3 sampleInput(vec2 uv) {
    vec2 cuv = clamp(uv, 0.0, 1.0);
    if (uIsPrefilter == 0) {
        return max(texture(uSourceTex, cuv).rgb, vec3(0.0));
    }

    // Use texelFetch so GL_LINEAR between background and a thin halo never dips mask.a <= 0.001 and leaks halo RGB.
    ivec2 maskSize = textureSize(uHaloMaskTex, 0);
    ivec2 maskCoord = clamp(ivec2(cuv * vec2(maskSize)), ivec2(0), max(maskSize - ivec2(1), ivec2(0)));
    vec4 mask = texelFetch(uHaloMaskTex, maskCoord, 0);
    vec3 emissive = mask.a <= 0.001 ? max(mask.rgb, vec3(0.0)) : vec3(0.0);

    vec3 bloom = vec3(0.0);
    if (uBloomIntensity > 0.0) {
        vec3 hdr = max(texture(uSourceTex, cuv).rgb, vec3(0.0));
        float luma = dot(hdr, vec3(0.2126, 0.7152, 0.0722));
        float threshold = 0.85;
        float knee = 0.25;
        float soft = clamp(luma - threshold + knee, 0.0, 2.0 * knee);
        soft = soft * soft / (4.0 * knee + 1e-4);
        float contribution = max(soft, luma - threshold) / max(luma, 1e-4);
        bloom = hdr * max(contribution, 0.0);
    }
    return emissive + bloom;
}

void main() {
    // 5-tap Dual-Kawase downsample filter.
    vec2 hp = uTexelSize * 0.5;
    vec3 sum = sampleInput(vUv) * 4.0;
    sum += sampleInput(vUv - hp);
    sum += sampleInput(vUv + hp);
    sum += sampleInput(vUv + vec2(hp.x, -hp.y));
    sum += sampleInput(vUv + vec2(-hp.x, hp.y));
    oColor = vec4(sum * (1.0 / 8.0), 1.0);
}
