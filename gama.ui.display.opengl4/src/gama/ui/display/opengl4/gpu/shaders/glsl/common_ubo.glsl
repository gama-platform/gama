// Shared OpenGL 4.1 Core (#version 410 core) std140 UBO declarations and bit-unpacking helpers.
// Included after line 1 (#version 410 core). NO layout(binding = ...) qualifiers (GL 4.2+ only).

layout(std140) uniform FrameUBO {
    mat4 uView;            // offset 0
    mat4 uProjection;      // offset 64
    mat4 uViewProj;        // offset 128
    mat4 uInvViewProj;     // offset 192
    vec4 uCameraPosTime;   // offset 256: (eyeX, eyeY, eyeZ, timeSeconds)
    vec4 uViewportDpi;     // offset 272: (physW, physH, logicalW, logicalH)
    vec4 uAmbientFlags;    // offset 288: (ambientR, ambientG, ambientB, intBitsToFloat(flags))
    vec4 uEffectParams;    // offset 304: (aoIntensity, bloomIntensity, shadowResolution, dpiScale)
    vec4 uWorldDims;       // offset 320: (worldW, worldH, maxEnvDim, zNear)
    vec4 uGroundToon;      // offset 336: (groundAmbientR, groundAmbientG, groundAmbientB, toonBands)
    vec4 uExtraEffects;    // offset 352: (specularIntensity, 0, 0, 0)
};                         // total 368 B

struct LightEntry {
    vec4 position;         // offset +0:  (px/dx, py/dy, pz/dz, 0=directional / 1=positional)
    vec4 colorKind;        // offset +16: (r, g, b, kind)
    vec4 attenuation;      // offset +32: (attenConst, attenLin, attenQuad, spotCutoffCos)
    vec4 spotDirBias;      // offset +48: (dx, dy, dz, shadowBias)
    vec4 shadowMeta;       // offset +64: (shadowIndex, 0, 0, 0)
};                         // total 80 B

layout(std140) uniform LightsUBO {
    ivec4 uLightCounts;    // offset 0: (lightCount, shadowCount, 0, 0)
    LightEntry uLights[16];// offset 16: 16 * 80 = 1280 B
    mat4 uShadowMatrices[4];// offset 1296: 4 * 64 = 256 B
};                         // total 1552 B

layout(std140) uniform LayerUBO {
    mat4 uLayerModel;      // offset 0 (64 B)
    mat3 uLayerNormalMat;  // offset 64 (48 B std140)
    vec4 uLayerParams;     // offset 112: (layerAlpha, zOffset, intBitsToFloat(layerId), intBitsToFloat(layerFlags))
    vec4 uTintParams;      // offset 128: (tintR, tintG, tintB, tintA)
};                         // total 144 B

// Frame flag bits matching UniformBuffers.java.
const uint FRAME_FLAG_LIGHTING_ON  = 1u;
const uint FRAME_FLAG_WIREFRAME    = 2u;
const uint FRAME_FLAG_MAP_ORDER    = 4u;
const uint FRAME_FLAG_ORTHO        = 8u;
const uint FRAME_FLAG_SHADOWS      = 16u;
const uint FRAME_FLAG_SPECULAR      = 32u;
const uint FRAME_FLAG_PICKING_PASS  = 64u;
const uint FRAME_FLAG_HEMISPHERE    = 128u;
const uint FRAME_FLAG_HDR_UNCLAMPED = 256u;

// Instance / batch flag bits matching VertexLayouts.java (bits 24..29, clear of 24-bit pick ID).
const uint FLAG_LIT         = 1u << 24u;
const uint FLAG_CAST_SHADOW = 1u << 25u;
const uint FLAG_SELECTED    = 1u << 26u;
const uint FLAG_TEXTURED    = 1u << 27u;
const uint FLAG_PREMULTIPLY = 1u << 28u;
const uint FLAG_ATLAS_UV    = 1u << 29u;

uint frameFlags() {
    return floatBitsToUint(uAmbientFlags.w);
}

bool isLightingOn() {
    return (frameFlags() & FRAME_FLAG_LIGHTING_ON) != 0u;
}

bool isWireframe() {
    return (frameFlags() & FRAME_FLAG_WIREFRAME) != 0u;
}

bool isMapOrder() {
    return (frameFlags() & FRAME_FLAG_MAP_ORDER) != 0u;
}

bool isOrtho() {
    return (frameFlags() & FRAME_FLAG_ORTHO) != 0u;
}

bool isShadowsOn() {
    return (frameFlags() & FRAME_FLAG_SHADOWS) != 0u;
}

bool isSpecularOn() {
    return (frameFlags() & FRAME_FLAG_SPECULAR) != 0u;
}

float getSpecularIntensity() {
    return isSpecularOn() ? max(uExtraEffects.x, 0.0) : 0.0;
}

bool isPickingPass() {
    return (frameFlags() & FRAME_FLAG_PICKING_PASS) != 0u;
}

bool isHemisphereOn() {
    return (frameFlags() & FRAME_FLAG_HEMISPHERE) != 0u;
}

bool isHdrUnclamped() {
    return (frameFlags() & FRAME_FLAG_HDR_UNCLAMPED) != 0u;
}

// Explicit bit-shift RGBA8 unpack (unpackUnorm4x8 requires GLSL 420+).
vec4 unpackRgba8(uint c) {
    return vec4(
        float(c & 0xFFu),
        float((c >> 8u) & 0xFFu),
        float((c >> 16u) & 0xFFu),
        float((c >> 24u) & 0xFFu)
    ) * (1.0 / 255.0);
}

// Explicit IEEE-754 binary16 unpack (unpackHalf2x16 requires GLSL 420+).
float decodeHalf16(uint h) {
    uint s = (h & 0x8000u) << 16u;
    uint e = (h >> 10u) & 0x1Fu;
    uint m = h & 0x03FFu;
    if (e == 0u) {
        if (m == 0u) {
            return uintBitsToFloat(s);
        }
        float v = float(m) * exp2(-24.0);
        return s != 0u ? -v : v;
    }
    if (e == 31u) {
        return uintBitsToFloat(s | 0x7F800000u | (m << 13u));
    }
    return uintBitsToFloat(s | ((e + 112u) << 23u) | (m << 13u));
}

vec2 unpackHalf2(uint packed) {
    return vec2(decodeHalf16(packed & 0xFFFFu), decodeHalf16((packed >> 16u) & 0xFFFFu));
}

// Bounded depth-aware WBOIT weight preventing RGBA16F accumulation overflow while keeping near-over-far ordering.
// Accepts gl_FragCoord.z/.w as parameters so vertex shaders that include common_ubo.glsl remain valid GLSL 410 core.
float computeWboitWeight(float alpha, float fragZ, float fragW) {
    float d;
    if (uProjection[3][3] > 0.5) {
        // Orthographic projection: gl_FragCoord.z is already linear in [0, 1].
        d = clamp(fragZ, 0.0, 1.0) * 4.0;
    } else {
        // Perspective projection: 1 / gl_FragCoord.w is positive eye-space depth; normalize by world scale.
        float eyeZ = 1.0 / max(fragW, 1e-6);
        d = eyeZ / max(uWorldDims.z, 1.0);
    }
    float d2 = d * d;
    return alpha * clamp(1.0 / (1e-2 + 0.25 * d2 + 0.02 * d2 * d2), 1e-2, 100.0);
}
