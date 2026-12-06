#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in vec2 v_TexCoord;
in vec4 v_Color;

out vec4 fragColor;

void main() {
    vec4 texColor = texture(Sampler0, v_TexCoord);
    if (texColor.a < 0.1) discard;
    
    fragColor = texColor * v_Color * ColorModulator;
}
