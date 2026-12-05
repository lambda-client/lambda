#version 330

#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in vec4 v_Color;
in vec3 v_RayTarget;
in float v_Radius;
in float v_Glow;
flat in vec3 v_Start;
flat in vec3 v_End;
flat in vec3 v_Camera;
flat in vec4 v_Style;
flat in float v_PixelScale;

out vec4 fragColor;

const float NEAR_FADE_START = 0.3;
const float NEAR_FADE_END = 1.2;

void main() {
    vec3 rayDir = normalize(v_RayTarget - v_Camera);
    vec3 axis = v_End - v_Start;
    vec3 toStart = v_Camera - v_Start;
    float axisAxis = dot(axis, axis);
    float axisRay = dot(axis, rayDir);
    float axisStart = dot(axis, toStart);
    float rayStart = dot(rayDir, toStart);
    float spread = axisAxis - axisRay * axisRay;
    float t = spread > 1.0e-7 * axisAxis ? clamp((axisStart - rayStart * axisRay) / spread, 0.0, 1.0) : 0.0;
    float reach = max(t * axisRay - rayStart, 0.0);
    float dist = length(v_Camera + rayDir * reach - (v_Start + axis * t));

    float pixel = max(reach * v_PixelScale, 1.0e-6);
    float radius = max(v_Radius, pixel * 0.5);
    float core = (1.0 - smoothstep(-pixel, pixel, dist - radius)) * min(2.0 * v_Radius / pixel, 1.0);

    float pulse = 0.0;
    if (v_Style.y > 0.0) {
        float along = v_Style.w > 0.0 ? t * sqrt(axisAxis) / v_Style.w : 0.0;
        float phase = fract((v_Style.z + along - GameTime * 1200.0) / v_Style.y);
        pulse = phase * phase * phase;
    }

    float halo = 0.0;
    if (v_Glow > 0.0) {
        float fade = clamp(1.0 - (dist - radius) / v_Glow, 0.0, 1.0);
        halo = fade * fade * fade * (0.3 + 0.1 * pulse);
    }

    float alpha = max(core, halo) * smoothstep(NEAR_FADE_START, NEAR_FADE_END, reach);
    if (alpha < 0.004) {
        discard;
    }

    vec4 color = v_Color * ColorModulator;
    if (v_Glow > 0.0 || v_Style.y > 0.0) {
        float hot = 1.0 - smoothstep(0.0, radius, dist);
        color.rgb = mix(color.rgb, vec3(1.0), clamp(0.22 * hot * step(0.0001, v_Glow) + 0.2 * pulse * core, 0.0, 0.6));
    }
    float opacity = color.a * alpha;
    fragColor = vec4(color.rgb * opacity, opacity);
}
