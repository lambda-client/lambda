#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:globals.glsl>

uniform sampler2D Sampler0;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec4 sdfStyleParams;
flat in int v_LayerType;

out vec4 fragColor;

const float SDF_SPREAD = 16.0;

float coverage(float sdfValue, float edge, float pixel) {
    return clamp((sdfValue - edge) / pixel + 0.5, 0.0, 1.0);
}

void main() {
    float OutlineWidth = sdfStyleParams.x;
    float GlowRadius = sdfStyleParams.y;
    float ShadowSoftness = sdfStyleParams.z;
    float SDFThreshold = sdfStyleParams.w;

    vec2 atlasSize = vec2(textureSize(Sampler0, 0));
    float texelsPerPixel = (length(dFdx(v_TexCoord) * atlasSize) + length(dFdy(v_TexCoord) * atlasSize)) * 0.5;

    float sdfValue = texture(Sampler0, v_TexCoord).r;
    float pixel = max(texelsPerPixel, 0.0001) / (2.0 * SDF_SPREAD);

    int layerType = v_LayerType;

    float alpha;

    if (layerType == 3) {
        alpha = coverage(sdfValue, SDFThreshold, pixel);
    } else if (layerType == 2) {
        float outlineEdge = SDFThreshold - OutlineWidth;
        alpha = coverage(sdfValue, outlineEdge, pixel);
        float textMask = coverage(sdfValue, SDFThreshold, pixel);
        alpha = alpha * (1.0 - textMask);
    } else if (layerType == 1) {
        float glowEdge = (OutlineWidth > 0.001) ? (SDFThreshold - OutlineWidth) : SDFThreshold;
        float glowStart = glowEdge - GlowRadius;
        float glowEnd = glowEdge;
        alpha = smoothstep(glowStart, glowEnd, sdfValue) * 0.6;
        float outlineMask = coverage(sdfValue, glowEdge, pixel);
        alpha = alpha * (1.0 - outlineMask);
    } else {
        float shadowStart = SDFThreshold - ShadowSoftness - 0.15;
        float shadowEnd = SDFThreshold - 0.1;
        alpha = smoothstep(shadowStart, shadowEnd, sdfValue) * 0.5;
    }

    vec4 result = vec4(v_Color.rgb, alpha * v_Color.a);

    if (result.a <= 0.005) discard;

    result *= ColorModulator;

    fragColor = result;
}
