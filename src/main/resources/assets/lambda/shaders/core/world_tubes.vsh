#version 330

#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec3 Normal;
in float LineWidth;
in vec4 Dash;
in vec4 Style;
in vec3 Tangent;

out vec4 v_Color;
out vec3 v_RayTarget;
out float v_Radius;
out float v_Glow;
flat out vec3 v_Start;
flat out vec3 v_End;
flat out vec3 v_Camera;
flat out vec4 v_Style;
flat out float v_PixelScale;

void main() {
    int vertexIndex = gl_VertexID % 4;
    bool isStart = (vertexIndex < 2);
    float side = (vertexIndex == 0 || vertexIndex == 3) ? -1.0 : 1.0;

    float segmentLength = length(Normal);
    vec3 lineDir = Normal / segmentLength;

    vec3 pos = Position + ModelOffset;
    vec3 lineCenter = isStart ? (pos + Normal * 0.5) : (pos - Normal * 0.5);
    vec3 lineStart = lineCenter - lineDir * (segmentLength * 0.5);
    vec3 lineEnd = lineCenter + lineDir * (segmentLength * 0.5);
    vec3 thisPoint = isStart ? lineStart : lineEnd;

    mat3 rotationInv = transpose(mat3(ModelViewMat));
    vec3 cameraPos = rotationInv * (-vec3(ModelViewMat[3]));
    vec3 toCamera = normalize(cameraPos - lineCenter);

    vec3 right = cross(lineDir, toCamera);
    if (length(right) < 0.001) {
        right = cross(toCamera, vec3(0.0, 1.0, 0.0));
        if (length(right) < 0.001) {
            right = cross(toCamera, vec3(1.0, 0.0, 0.0));
        }
    }
    right = normalize(right);
    vec3 along = normalize(cross(toCamera, right));
    if (dot(along, lineDir) < 0.0) {
        along = -along;
    }

    float viewDepth = -(ModelViewMat * vec4(thisPoint, 1.0)).z;
    float tanHalfFov = 1.0 / ProjMat[1][1];
    float pixelScale = (tanHalfFov * 2.0) / ScreenSize.y;
    float worldPixelSize = viewDepth * pixelScale;

    float width = LineWidth < 0.0 ? -LineWidth * 2.0 * viewDepth * tanHalfFov : LineWidth;
    if (LineWidth > 0.0 && (Style.x > 0.0 || Style.y > 0.0)) {
        width = max(width, worldPixelSize * 2.5);
    }
    float radius = width * 0.5;
    float glow = Style.x > 0.0 ? max(Style.x * width, worldPixelSize * 2.0) : 0.0;
    float bound = (radius + glow + worldPixelSize * 2.0) * 1.2;

    vec3 expanded = thisPoint + right * side * bound + along * (isStart ? -bound : bound);

    gl_Position = ProjMat * ModelViewMat * vec4(expanded, 1.0);

    v_Color = Color;
    v_RayTarget = expanded;
    v_Radius = radius;
    v_Glow = glow;
    v_Start = lineStart;
    v_End = lineEnd;
    v_Camera = cameraPos;
    v_Style = Style;
    v_PixelScale = pixelScale;
}
