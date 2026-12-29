#version 330
#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in vec3 Position;
in vec4 Color;
#ifdef EDGE_ANTIALIAS
in vec3 Next;
in vec3 Opposite;
in vec3 Previous;

noperspective out vec4 v_EdgeDistance;

const float NEAR_CLIP = 0.05;
const float MIN_EDGE = 0.0001;
const float MAX_STEP = 0.5;

vec2 inwardNormal(vec2 from, vec2 to, float winding) {
    vec2 edge = to - from;
    return winding * vec2(-edge.y, edge.x) / max(length(edge), MIN_EDGE);
}
#endif

out vec4 v_Color;

void place() {
    mat4 transform = ProjMat * ModelViewMat;
    vec4 clip = transform * vec4(Position + ModelOffset, 1.0);
    
    gl_Position = clip;
    v_Color = Color;
    
#ifdef EDGE_ANTIALIAS
    v_EdgeDistance = vec4(1000.0);
    
    vec4 clipNext = transform * vec4(Next + ModelOffset, 1.0);
    vec4 clipOpposite = transform * vec4(Opposite + ModelOffset, 1.0);
    vec4 clipPrevious = transform * vec4(Previous + ModelOffset, 1.0);
    if (min(min(clip.w, clipNext.w), min(clipOpposite.w, clipPrevious.w)) < NEAR_CLIP) return;
    
    vec2 p0 = (clip.xy / clip.w * 0.5 + 0.5) * ScreenSize;
    vec2 p1 = (clipNext.xy / clipNext.w * 0.5 + 0.5) * ScreenSize;
    vec2 p2 = (clipOpposite.xy / clipOpposite.w * 0.5 + 0.5) * ScreenSize;
    vec2 p3 = (clipPrevious.xy / clipPrevious.w * 0.5 + 0.5) * ScreenSize;
    
    vec2 toNext = p1 - p0;
    vec2 toPrevious = p3 - p0;
    float area = toNext.x * toPrevious.y - toNext.y * toPrevious.x;
    if (abs(area) < MIN_EDGE) return;
    float winding = sign(area);
    
    vec2 n0 = inwardNormal(p0, p1, winding);
    vec2 n1 = inwardNormal(p1, p2, winding);
    vec2 n2 = inwardNormal(p2, p3, winding);
    vec2 n3 = inwardNormal(p3, p0, winding);
    
    vec2 pixel = p0 - 0.5 * (n0 + n3) / max(1.0 + dot(n0, n3), 0.25);
    vec4 distances = vec4(dot(n0, pixel - p0), dot(n1, pixel - p1), dot(n2, pixel - p2), dot(n3, pixel - p3));
    
    int corner = gl_VertexID % 4;
    if (corner == 0) v_EdgeDistance = distances;
    else if (corner == 1) v_EdgeDistance = distances.wxyz;
    else if (corner == 2) v_EdgeDistance = distances.zwxy;
    else v_EdgeDistance = distances.yzwx;
    
    vec2 ndc = pixel / ScreenSize * 2.0 - 1.0;
    vec4 edgeNext = clipNext - clip;
    vec4 edgePrevious = clipPrevious - clip;
    vec2 alongNext = edgeNext.xy - ndc * edgeNext.w;
    vec2 alongPrevious = edgePrevious.xy - ndc * edgePrevious.w;
    vec2 target = ndc * clip.w - clip.xy;
    float det = alongNext.x * alongPrevious.y - alongPrevious.x * alongNext.y;

    gl_Position = vec4(ndc * clip.w, clip.z, clip.w);
    if (abs(det) < 0.0000001) return;

    float stepNext = (target.x * alongPrevious.y - alongPrevious.x * target.y) / det;
    float stepPrevious = (alongNext.x * target.y - target.x * alongNext.y) / det;
    if (max(abs(stepNext), abs(stepPrevious)) > MAX_STEP) return;

    vec4 expanded = clip + edgeNext * stepNext + edgePrevious * stepPrevious;
    if (expanded.w >= NEAR_CLIP) gl_Position = expanded;
#endif
}

void main() {
    place();
    gl_Position.z = min(gl_Position.z, gl_Position.w);
}
