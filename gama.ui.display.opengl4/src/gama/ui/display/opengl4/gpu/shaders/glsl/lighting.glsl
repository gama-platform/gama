// Shared OpenGL 4.1 Core (#version 410 core) world-space lighting & hardware-PCF shadow helpers.
// Requires common_ubo.glsl to be included beforehand.

uniform sampler2DArrayShadow uShadowMaps;

const vec2 POISSON_DISK_9[9] = vec2[9](
    vec2( 0.000000,  0.000000),
    vec2(-0.326212, -0.405810),
    vec2(-0.840144, -0.073580),
    vec2(-0.695914,  0.457137),
    vec2(-0.203345,  0.620716),
    vec2( 0.962340, -0.194983),
    vec2( 0.473434, -0.480026),
    vec2( 0.519456,  0.767022),
    vec2( 0.185461, -0.893124)
);

// Matches ShadowPass spot FOV clamp [2 deg, 150 deg] (half-angle [1 deg, 75 deg]).
const float SPOT_MIN_COS = 0.258819045;
const float SPOT_MAX_COS = 0.999847695;

float sampleShadow(int shadowIndex, vec3 worldPos, vec3 worldNormal, vec3 lightDir, int lightKind, float lightDist,
        float spotCosOuter, float bias) {
    if (!isShadowsOn() || shadowIndex < 0 || shadowIndex >= uLightCounts.y || shadowIndex >= 4) {
        return 1.0;
    }

    float nLenSq = dot(worldNormal, worldNormal);
    vec3 N = nLenSq > 1e-12 ? worldNormal * inversesqrt(nLenSq) : vec3(0.0, 0.0, 1.0);
    float lLenSq = dot(lightDir, lightDir);
    vec3 L = lLenSq > 1e-12 ? lightDir * inversesqrt(lLenSq) : vec3(0.0, 0.0, 1.0);
    float cosTheta = clamp(abs(dot(N, L)), 0.0, 1.0);

    float shadowRes = max(uEffectParams.z, 256.0);
    float texelWorld;
    if (lightKind == 2) {
        float c = spotCosOuter > 0.0 ? clamp(spotCosOuter, SPOT_MIN_COS, SPOT_MAX_COS) : SPOT_MIN_COS;
        float tanHalfFov = sqrt(max(1.0 - c * c, 0.0)) / c;
        texelWorld = max(lightDist, 0.01) * (2.0 * tanHalfFov / shadowRes);
    } else {
        // Matches ShadowPass directional radius = max(max(maxEnvDim, 1.0) * 0.85, 1.0).
        float radius = max(max(uWorldDims.z, 1.0) * 0.85, 1.0);
        texelWorld = (2.0 * radius) / shadowRes;
    }
    // Keep normalOffset strictly in world units and safeBias strictly in normalized depth-compare units.
    float normalOffset = texelWorld * (0.5 + 1.5 * (1.0 - cosTheta));
    float safeBias = max(bias, 0.0);
    float depthBias = max(safeBias * (1.0 - cosTheta), safeBias * 0.25);

    vec4 lightClip = uShadowMatrices[shadowIndex] * vec4(worldPos + N * normalOffset, 1.0);
    if (lightClip.w <= 0.0) {
        return 1.0;
    }
    vec3 proj = (lightClip.xyz / lightClip.w) * 0.5 + 0.5;
    if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) {
        return 1.0;
    }

    // Rotate the 9-tap Poisson disk per fragment using interleaved gradient noise to trade banding for subtle grain.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float angle = noise * 6.2831853;
    float s = sin(angle);
    float c = cos(angle);
    mat2 rot = mat2(c, s, -s, c);

    float radius = 1.5 / shadowRes;
    float compareDepth = proj.z - depthBias;
    float layer = float(shadowIndex);
    float lit = 0.0;
    for (int i = 0; i < 9; ++i) {
        vec2 offset = (rot * POISSON_DISK_9[i]) * radius;
        lit += texture(uShadowMaps, vec4(proj.xy + offset, layer, compareDepth));
    }
    lit *= (1.0 / 9.0);

    // Smoothly fade toward lit near shadow frustum borders so no hard shadow-box seam appears.
    float edgeDist = min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y));
    float fade = smoothstep(0.0, 0.05, edgeDist) * (1.0 - smoothstep(0.95, 1.0, proj.z));
    return mix(1.0, lit, fade);
}

vec3 computeFragmentLighting(vec3 baseRgb, vec3 worldPos, vec3 worldNormal, bool frontFacing) {
    float nLenSq = dot(worldNormal, worldNormal);
    vec3 N = nLenSq > 1e-12 ? worldNormal * inversesqrt(nLenSq) : vec3(0.0, 0.0, 1.0);
    if (!frontFacing) {
        N = -N;
    }

    vec3 ambientCol = uAmbientFlags.rgb;
    if (isHemisphereOn()) {
        // Blend smoothly between ground-bounce (N.z = -1) and sky ambient (N.z = +1) along world +Z up.
        float hemiT = clamp(N.z * 0.5 + 0.5, 0.0, 1.0);
        ambientCol = mix(uGroundToon.rgb, uAmbientFlags.rgb, hemiT);
    }

    vec3 illum = ambientCol;
    vec3 spec = vec3(0.0);
    float specStrength = getSpecularIntensity();
    bool doSpec = specStrength > 0.0;
    float toonBands = uGroundToon.w;
    bool doToon = toonBands >= 2.0;
    vec3 V = vec3(0.0, 0.0, 1.0);
    if (doSpec) {
        vec3 toEye = uCameraPosTime.xyz - worldPos;
        float vLenSq = dot(toEye, toEye);
        if (vLenSq > 1e-12) {
            V = toEye * inversesqrt(vLenSq);
        }
    }

    int count = min(uLightCounts.x, 16);
    for (int i = 0; i < count; ++i) {
        LightEntry light = uLights[i];
        int kind = int(round(light.colorKind.w));
        if (kind == 3) {
            illum += light.colorKind.rgb;
            continue;
        }

        vec3 L;
        float atten = 1.0;
        float lightDist = 0.0;
        if (light.position.w == 0.0) {
            float lLenSq = dot(light.position.xyz, light.position.xyz);
            L = lLenSq > 1e-12 ? light.position.xyz * inversesqrt(lLenSq) : vec3(0.0, 0.0, 1.0);
        } else {
            vec3 toLight = light.position.xyz - worldPos;
            float dSq = dot(toLight, toLight);
            float d = sqrt(max(dSq, 1e-12));
            lightDist = d;
            L = toLight / d;
            atten = 1.0 / max(dot(light.attenuation.xyz, vec3(1.0, d, dSq)), 1e-6);

            float spotCutoff = light.attenuation.w;
            if (spotCutoff > -1.0) {
                float sdLenSq = dot(light.spotDirBias.xyz, light.spotDirBias.xyz);
                vec3 spotDir = sdLenSq > 1e-12 ? light.spotDirBias.xyz * inversesqrt(sdLenSq) : vec3(0.0, 0.0, -1.0);
                if (dot(-L, spotDir) < spotCutoff) {
                    atten = 0.0;
                }
            }
        }

        float nDotL = max(dot(N, L), 0.0);
        if (nDotL > 0.0 && atten > 0.0) {
            int shadowIndex = light.shadowMeta.x < 0.0 ? -1 : int(round(light.shadowMeta.x));
            float shadow = sampleShadow(shadowIndex, worldPos, N, L, kind, lightDist, light.attenuation.w,
                    light.spotDirBias.w);
            float diffuse = nDotL;
            if (doToon) {
                // Quantize diffuse intensity into clean toon bands with anti-aliased transitions.
                float scaled = nDotL * toonBands;
                float band = floor(scaled);
                float frac = fract(scaled);
                diffuse = (band + smoothstep(0.45, 0.55, frac)) / toonBands;
                shadow = smoothstep(0.35, 0.65, shadow);
            }
            float factor = atten * shadow;
            illum += light.colorKind.rgb * (diffuse * factor);

            if (doSpec) {
                vec3 hVec = L + V;
                float hLenSq = dot(hVec, hVec);
                if (hLenSq > 1e-12) {
                    vec3 H = hVec * inversesqrt(hLenSq);
                    float rawSpec = pow(max(dot(N, H), 0.0), 32.0);
                    float s = doToon ? smoothstep(0.10, 0.14, rawSpec) * 0.30 : rawSpec * 0.25;
                    spec += light.colorKind.rgb * (s * specStrength * factor);
                }
            }
        }
    }

    vec3 lit = baseRgb * illum + spec;
    return isHdrUnclamped() ? max(lit, vec3(0.0)) : clamp(lit, 0.0, 1.0);
}
