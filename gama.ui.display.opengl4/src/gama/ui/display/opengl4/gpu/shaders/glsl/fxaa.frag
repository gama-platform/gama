#version 410 core

// Post-composite FXAA 3.11 Quality span anti-aliasing pass for the 3D scene (executed BEFORE OverlayPass
// so all 2D HUD text, charts, and UI controls remain pixel-exact sharp while 3D polygon silhouettes,
// screen-space outlines, coplanar borders, and cel-shaded toon bands are smoothly anti-aliased along long
// shallow spans). Reads perceptual Rec. 709 luma precomputed in uSourceTex.a by composite.frag.

uniform sampler2D uSourceTex;
uniform vec2 uInvTexSize;

in vec2 vUv;
layout(location = 0) out vec4 oColor;

const float EDGE_THRESHOLD_MIN = 0.0312;
const float EDGE_THRESHOLD_REL = 0.0833;
const float SUBPIX_QUALITY     = 0.55;

const float STEP_SIZES[12] = float[12](
    1.0, 1.0, 1.0, 1.0, 1.5, 2.0, 2.0, 2.0, 2.0, 2.0, 4.0, 8.0
);

float sampleLuma(vec2 uv) {
    return texture(uSourceTex, uv).a;
}

// ---------------------------------------------------------------------------------------------------------------
// Thin-line path. FXAA treats every edge as a boundary between two regions and fades the centre pixel toward one
// neighbour in proportion to its position along the staircase run. Applied to a hard 1-px line (aliased screen-space
// outlines, wireframes), this removes ink without giving it to the next row, turning long shallow runs - typical of
// top-down views - into a dashed sawtooth. Here, such lines are instead anti-aliased Wu-style: along each run the
// ink is split between the line row and the row it steps towards, so coverage is conserved and lines stay continuous.
// ---------------------------------------------------------------------------------------------------------------

const int LINE_MAX_STEPS = 24;
const float RIDGE_MIN_CONTRAST = 0.06;

// Contrast of pixel `uv` as a 1-px luminance ridge/valley across `perp` (0.0 when it is not one).
float ridgeContrast(vec2 uv, vec2 perp, float lumaC) {
    float da = sampleLuma(uv + perp) - lumaC;
    float db = sampleLuma(uv - perp) - lumaC;
    if (da * db <= 0.0) {
        return 0.0;
    }
    float c = min(abs(da), abs(db));
    return c >= RIDGE_MIN_CONTRAST ? c : 0.0;
}

// Signed sub-pixel offset (in pixels, along +perp) of the true line centre at the ridge pixel `uv`, derived from the
// extent of its staircase run and the direction in which the line steps at both ends. 0.0 when the pixel is not on
// a monotonic staircase (axis-aligned runs, line ends, corners).
float lineOffset(vec2 uv, vec2 tangent, vec2 perp, float lumaC, float contrast) {
    float tol = 0.5 * contrast;
    int nl = 0;
    int nr = 0;
    bool openL = true;
    bool openR = true;
    for (int k = 1; k <= LINE_MAX_STEPS; k++) {
        if (openL) {
            if (abs(sampleLuma(uv - tangent * float(k)) - lumaC) < tol) nl = k; else openL = false;
        }
        if (openR) {
            if (abs(sampleLuma(uv + tangent * float(k)) - lumaC) < tol) nr = k; else openR = false;
        }
        if (!openL && !openR) {
            break;
        }
    }
    if (openL || openR) {
        return 0.0; // run longer than the search window: near axis-aligned, nothing to redistribute
    }
    vec2 endL = uv - tangent * float(nl + 1);
    vec2 endR = uv + tangent * float(nr + 1);
    float stepL = abs(sampleLuma(endL + perp) - lumaC) < tol ? 1.0 : (abs(sampleLuma(endL - perp) - lumaC) < tol ? -1.0 : 0.0);
    float stepR = abs(sampleLuma(endR + perp) - lumaC) < tol ? 1.0 : (abs(sampleLuma(endR - perp) - lumaC) < tol ? -1.0 : 0.0);
    if (stepR == 0.0 || stepL != -stepR) {
        return 0.0;
    }
    float runLen = float(nl + nr + 1);
    return ((float(nl) + 0.5) / runLen - 0.5) * stepR;
}

// Classifies `uv` as a hard thin line. Returns the contrast (0.0 if not a line); `horizontal` tells its orientation.
float classifyLine(vec2 uv, float lumaC, out bool horizontal) {
    float cH = ridgeContrast(uv, vec2(0.0, uInvTexSize.y), lumaC); // ridge across rows -> horizontal-ish line
    float cV = ridgeContrast(uv, vec2(uInvTexSize.x, 0.0), lumaC);
    horizontal = cH >= cV;
    return max(cH, cV);
}

// Applies the thin-line path to the current pixel. Returns true (with oColor written) when it handled the pixel.
bool resolveThinLine(vec3 colM, float lumaM) {
    bool horizontal;
    float contrast = classifyLine(vUv, lumaM, horizontal);
    if (contrast > 0.0) {
        vec2 tangent = horizontal ? vec2(uInvTexSize.x, 0.0) : vec2(0.0, uInvTexSize.y);
        vec2 perp = horizontal ? vec2(0.0, uInvTexSize.y) : vec2(uInvTexSize.x, 0.0);
        float e = lineOffset(vUv, tangent, perp, lumaM, contrast);
        // The line keeps (1 - |e|) of this pixel; the area it vacates shows what lies on the opposite side.
        vec3 behind = texture(uSourceTex, vUv - perp * sign(e)).rgb;
        oColor = vec4(mix(colM, behind, abs(e)), 1.0);
        return true;
    }
    // Not a line itself: gather the ink a neighbouring line hands over to this pixel.
    float best = 0.0;
    vec3 bestCol = colM;
    for (int i = 0; i < 4; i++) {
        vec2 d = (i == 0) ? vec2(0.0, uInvTexSize.y) : (i == 1) ? vec2(0.0, -uInvTexSize.y)
                : (i == 2) ? vec2(uInvTexSize.x, 0.0) : vec2(-uInvTexSize.x, 0.0);
        vec2 q = vUv + d;
        float lumaQ = sampleLuma(q);
        bool qHorizontal;
        float cQ = classifyLine(q, lumaQ, qHorizontal);
        // Only lines running perpendicular to the direction of this pixel can shift towards it.
        if (cQ <= 0.0 || qHorizontal != (i < 2)) {
            continue;
        }
        vec2 tangent = qHorizontal ? vec2(uInvTexSize.x, 0.0) : vec2(0.0, uInvTexSize.y);
        vec2 perp = qHorizontal ? vec2(0.0, uInvTexSize.y) : vec2(uInvTexSize.x, 0.0);
        float eQ = lineOffset(q, tangent, perp, lumaQ, cQ);
        // This pixel lies at -d from the line; it receives ink when the line centre shifts that way.
        float towardMe = -eQ * sign(dot(d, perp));
        if (towardMe > best) {
            best = towardMe;
            bestCol = texture(uSourceTex, q).rgb;
        }
    }
    if (best > 0.0) {
        oColor = vec4(mix(colM, bestCol, best), 1.0);
        return true;
    }
    return false;
}

void main() {
    vec4 rgblM = texture(uSourceTex, vUv);
    float lumaM = rgblM.a;

    float lumaN = sampleLuma(vUv + vec2( 0.0,  uInvTexSize.y));
    float lumaS = sampleLuma(vUv + vec2( 0.0, -uInvTexSize.y));
    float lumaE = sampleLuma(vUv + vec2( uInvTexSize.x,  0.0));
    float lumaW = sampleLuma(vUv + vec2(-uInvTexSize.x,  0.0));

    float lumaMin = min(lumaM, min(min(lumaN, lumaS), min(lumaE, lumaW)));
    float lumaMax = max(lumaM, max(max(lumaN, lumaS), max(lumaE, lumaW)));
    float lumaRange = lumaMax - lumaMin;

    if (lumaRange < max(EDGE_THRESHOLD_MIN, lumaMax * EDGE_THRESHOLD_REL)) {
        oColor = vec4(rgblM.rgb, 1.0);
        return;
    }

    if (resolveThinLine(rgblM.rgb, lumaM)) {
        return;
    }

    float lumaNW = sampleLuma(vUv + vec2(-uInvTexSize.x,  uInvTexSize.y));
    float lumaNE = sampleLuma(vUv + vec2( uInvTexSize.x,  uInvTexSize.y));
    float lumaSW = sampleLuma(vUv + vec2(-uInvTexSize.x, -uInvTexSize.y));
    float lumaSE = sampleLuma(vUv + vec2( uInvTexSize.x, -uInvTexSize.y));

    float lumaNS = lumaN + lumaS;
    float lumaWE = lumaW + lumaE;
    float lumaNWSW = lumaNW + lumaSW;
    float lumaNENE = lumaNE + lumaSE;
    float lumaNWNE = lumaNW + lumaNE;
    float lumaSWSE = lumaSW + lumaSE;

    // 3x3 sub-pixel aliasing estimate (keeps fine interior textures crisp via SUBPIX_QUALITY = 0.55).
    float lumaAvg = (2.0 * (lumaNS + lumaWE) + lumaNWSW + lumaNENE) * (1.0 / 12.0);
    float subpixOffset1 = clamp(abs(lumaAvg - lumaM) / max(lumaRange, 1e-5), 0.0, 1.0);
    float subpixOffset2 = (-2.0 * subpixOffset1 + 3.0) * subpixOffset1 * subpixOffset1;
    float subpixFinal = subpixOffset2 * subpixOffset2 * SUBPIX_QUALITY;

    // Classify local edge orientation (horizontal vs vertical).
    float edgeHorz = abs(-2.0 * lumaW + lumaNWSW) + abs(-2.0 * lumaM + lumaNS) * 2.0 + abs(-2.0 * lumaE + lumaNENE);
    float edgeVert = abs(-2.0 * lumaN + lumaNWNE) + abs(-2.0 * lumaM + lumaWE) * 2.0 + abs(-2.0 * lumaS + lumaSWSE);
    bool isHorizontal = edgeHorz >= edgeVert;

    float luma1 = isHorizontal ? lumaS : lumaW;
    float luma2 = isHorizontal ? lumaN : lumaE;
    float grad1 = luma1 - lumaM;
    float grad2 = luma2 - lumaM;
    bool is1Steepest = abs(grad1) >= abs(grad2);

    // Protect 1-pixel thin line spines (local luminance ridges/valleys where both perpendicular neighbors lie on the
    // same side of lumaM) from perpendicular sub-pixel washout, while keeping full span-search smoothing on staircase steps.
    if (grad1 * grad2 > 0.0) {
        float minGrad = min(abs(grad1), abs(grad2));
        float ridge = clamp(minGrad / max(0.5 * lumaRange, 1e-5), 0.0, 1.0);
        subpixFinal *= (1.0 - ridge * 0.90);
    }

    float gradScaled = 0.25 * max(abs(grad1), abs(grad2));
    float stepLength = isHorizontal ? uInvTexSize.y : uInvTexSize.x;
    float lumaLocalAvg;
    if (is1Steepest) {
        stepLength = -stepLength;
        lumaLocalAvg = 0.5 * (luma1 + lumaM);
    } else {
        lumaLocalAvg = 0.5 * (luma2 + lumaM);
    }

    // Shift half a pixel perpendicular onto the edge boundary, then walk both directions along the tangent.
    vec2 currentUv = vUv;
    if (isHorizontal) {
        currentUv.y += stepLength * 0.5;
    } else {
        currentUv.x += stepLength * 0.5;
    }

    vec2 tangentStep = isHorizontal ? vec2(uInvTexSize.x, 0.0) : vec2(0.0, uInvTexSize.y);
    vec2 uv1 = currentUv - tangentStep;
    vec2 uv2 = currentUv + tangentStep;

    float lumaEnd1 = sampleLuma(uv1) - lumaLocalAvg;
    float lumaEnd2 = sampleLuma(uv2) - lumaLocalAvg;
    bool reached1 = abs(lumaEnd1) >= gradScaled;
    bool reached2 = abs(lumaEnd2) >= gradScaled;
    bool reachedBoth = reached1 && reached2;

    if (!reached1) uv1 -= tangentStep;
    if (!reached2) uv2 += tangentStep;

    if (!reachedBoth) {
        for (int i = 2; i < 12; i++) {
            if (!reached1) {
                lumaEnd1 = sampleLuma(uv1) - lumaLocalAvg;
                reached1 = abs(lumaEnd1) >= gradScaled;
            }
            if (!reached2) {
                lumaEnd2 = sampleLuma(uv2) - lumaLocalAvg;
                reached2 = abs(lumaEnd2) >= gradScaled;
            }
            if (reached1 && reached2) {
                break;
            }
            vec2 stepVec = tangentStep * STEP_SIZES[i];
            if (!reached1) uv1 -= stepVec;
            if (!reached2) uv2 += stepVec;
        }
    }

    float dist1 = isHorizontal ? (vUv.x - uv1.x) : (vUv.y - uv1.y);
    float dist2 = isHorizontal ? (uv2.x - vUv.x) : (uv2.y - vUv.y);
    bool isDirection1 = dist1 < dist2;
    float distFinal = min(dist1, dist2);
    float spanLength = max(dist1 + dist2, 1e-6);

    float pixelOffset = -distFinal / spanLength + 0.5;
    bool isLumaCenterSmaller = lumaM < lumaLocalAvg;
    bool correctVariation = ((isDirection1 ? lumaEnd1 : lumaEnd2) < 0.0) != isLumaCenterSmaller;
    float finalOffset = max(correctVariation ? pixelOffset : 0.0, subpixFinal);

    vec2 finalUv = vUv;
    if (isHorizontal) {
        finalUv.y += finalOffset * stepLength;
    } else {
        finalUv.x += finalOffset * stepLength;
    }

    oColor = vec4(texture(uSourceTex, finalUv).rgb, 1.0);
}
