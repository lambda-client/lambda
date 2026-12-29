#version 330

#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in vec3 Normal;

out vec2 v_TexCoord;
out vec4 v_Color;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position + ModelOffset, 1.0);
    
    vec3 n = normalize(Normal);
    float shade = min(n.x * n.x * 0.6 + n.y * n.y * (3.0 + n.y) * 0.25 + n.z * n.z * 0.8, 1.0);
    
    v_Color = vec4(Color.rgb * shade, Color.a);
    v_TexCoord = UV0;
}
