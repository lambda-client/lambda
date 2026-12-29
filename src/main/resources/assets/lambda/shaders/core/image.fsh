#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in vec2 v_TexCoord;
in vec4 v_Color;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, v_TexCoord) * v_Color * ColorModulator;
    
    if (color.a < 0.004) discard;
    
    fragColor = color;
}
