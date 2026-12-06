#version 330

#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec3 Normal;
in float LineWidth;
in vec4 Dash;

out vec4 v_Color;
noperspective out vec2 v_Pixel;
noperspective out vec4 v_NearPoint;
noperspective out vec4 v_FarPoint;
flat out vec3 v_ViewStart;
flat out vec3 v_ViewEnd;
flat out vec2 v_WorldRadius;
flat out float v_StartOffset;
flat out vec2 v_StartPixel;
flat out vec2 v_EndPixel;
flat out vec2 v_Radius;
flat out vec4 v_Dash;

const float NEAR_CLIP = 0.05;
const float PADDING = 1.0;

void main() {
    int vertexIndex = gl_VertexID % 4;
    bool isStart = (vertexIndex < 2);
    float side = (vertexIndex == 0 || vertexIndex == 3) ? -1.0 : 1.0;
    
    vec3 pos = Position + ModelOffset;
    vec3 lineStart = isStart ? pos : pos - Normal;
    vec3 lineEnd = lineStart + Normal;
    
    vec3 viewStart = (ModelViewMat * vec4(lineStart, 1.0)).xyz;
    vec3 viewEnd = (ModelViewMat * vec4(lineEnd, 1.0)).xyz;
    
    v_Color = Color;
    v_Dash = Dash;
    
    if (viewStart.z > -NEAR_CLIP && viewEnd.z > -NEAR_CLIP) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    
    float startOffset = 0.0;
    if (viewStart.z > -NEAR_CLIP) {
        float t = (-NEAR_CLIP - viewStart.z) / (viewEnd.z - viewStart.z);
        viewStart = mix(viewStart, viewEnd, t);
        startOffset = length(Normal) * t;
    } else if (viewEnd.z > -NEAR_CLIP) {
        viewEnd = mix(viewEnd, viewStart, (-NEAR_CLIP - viewEnd.z) / (viewStart.z - viewEnd.z));
    }
    
    vec4 clipStart = ProjMat * vec4(viewStart, 1.0);
    vec4 clipEnd = ProjMat * vec4(viewEnd, 1.0);
    vec2 pixelStart = (clipStart.xy / clipStart.w * 0.5 + 0.5) * ScreenSize;
    vec2 pixelEnd = (clipEnd.xy / clipEnd.w * 0.5 + 0.5) * ScreenSize;
    
    float pixelsPerUnit = ScreenSize.y * 0.5 * ProjMat[1][1];
    
    float radiusStart;
    float radiusEnd;
    if (LineWidth < 0.0) {
        radiusStart = -LineWidth * ScreenSize.y * 0.5;
        radiusEnd = radiusStart;
    } else {
        vec3 planeNormal = cross(viewEnd - viewStart, viewStart);
        float planeLength = length(planeNormal);
        float screenScale = planeLength > 0.000001 ? max(length(planeNormal.xy) / planeLength, 0.1) : 1.0;
        float scale = LineWidth * 0.5 * pixelsPerUnit / screenScale;
        radiusStart = scale / -viewStart.z;
        radiusEnd = scale / -viewEnd.z;
    }
    
    vec2 delta = pixelEnd - pixelStart;
    float pixelLength = length(delta);
    vec2 dir = pixelLength > 0.0001 ? delta / pixelLength : vec2(1.0, 0.0);
    vec2 perp = vec2(-dir.y, dir.x);
    
    float drawStart = max(radiusStart, 0.5);
    float drawEnd = max(radiusEnd, 0.5);
    float slope = pixelLength > 0.0001 ? (drawEnd - drawStart) / pixelLength : 1.0;
    float along = isStart ? -(drawStart + PADDING) : pixelLength + drawEnd + PADDING;
    
    float halfHeight;
    if (abs(slope) < 0.9) halfHeight = max((drawStart + along * slope) / sqrt(1.0 - slope * slope), 0.0) + PADDING;
    else halfHeight = max(drawStart, drawEnd) + PADDING;
    
    vec2 pixel = pixelStart + dir * along + perp * side * halfHeight;
    vec4 clip = isStart ? clipStart : clipEnd;
    vec2 ndc = pixel / ScreenSize * 2.0 - 1.0;
    
    gl_Position = vec4(ndc * clip.w, clip.z, clip.w);
    
    mat4 projInv = inverse(ProjMat);
    v_NearPoint = projInv * vec4(ndc, -1.0, 1.0);
    v_FarPoint = projInv * vec4(ndc, 1.0, 1.0);
    v_ViewStart = viewStart;
    v_ViewEnd = viewEnd;
    v_WorldRadius = LineWidth < 0.0
        ? vec2(drawStart * -viewStart.z, drawEnd * -viewEnd.z) / pixelsPerUnit
        : max(vec2(LineWidth * 0.5), vec2(-viewStart.z, -viewEnd.z) * 0.5 / pixelsPerUnit);
    
    v_StartOffset = startOffset;
    v_Pixel = pixel;
    v_StartPixel = pixelStart;
    v_EndPixel = pixelEnd;
    v_Radius = vec2(radiusStart, radiusEnd);
}
