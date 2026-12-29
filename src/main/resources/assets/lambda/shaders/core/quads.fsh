#version 330
#moj_import <minecraft:dynamictransforms.glsl>

in vec4 v_Color;
#ifdef EDGE_ANTIALIAS
noperspective in vec4 v_EdgeDistance;
#endif

out vec4 fragColor;

void main() {
    vec4 color = v_Color * ColorModulator;
#ifdef EDGE_ANTIALIAS
    vec4 coverage = clamp(v_EdgeDistance + 0.5, 0.0, 1.0);
    color.a *= max(coverage.x + coverage.z - 1.0, 0.0) * max(coverage.y + coverage.w - 1.0, 0.0);
#endif
    if (color.a <= 0.001) discard;
    fragColor = color;
}
