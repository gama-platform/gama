#version 410 core

in vec3 vNormal;
in vec3 vPos;
in vec4 vColor;

uniform int uLit;
uniform vec3 uEyePos;
uniform vec4 uOverrideColor;

out vec4 oColor;

void main() {
    if (uOverrideColor.a > 0.001) {
        oColor = uOverrideColor;
        return;
    }
    vec4 base = vColor;
    if (uLit == 0) {
        oColor = base;
        return;
    }
    vec3 n = length(vNormal) > 1e-4 ? normalize(vNormal) : vec3(0.0, 0.0, 1.0);
    if (!gl_FrontFacing) {
        n = -n;
    }
    // Two-point sculptural studio lighting + gentle hemisphere ambient so 3D surfaces and bars read clearly from any angle.
    vec3 keyDir = normalize(vec3(0.55, -0.45, 0.72));
    vec3 fillDir = normalize(vec3(-0.65, 0.50, 0.35));
    float diffKey = max(dot(n, keyDir), 0.0);
    float diffFill = max(dot(n, fillDir), 0.0);
    float hemi = 0.5 + 0.5 * n.z;
    float ambient = mix(0.32, 0.48, hemi);

    vec3 viewDir = normalize(uEyePos - vPos);
    vec3 halfVec = normalize(keyDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 36.0) * 0.16;

    vec3 litRgb = base.rgb * (ambient + 0.54 * diffKey + 0.22 * diffFill) + vec3(spec);
    oColor = vec4(clamp(litRgb, 0.0, 1.0), base.a);
}
