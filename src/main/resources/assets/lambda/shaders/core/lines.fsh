#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec4 v_Color;
noperspective in vec2 v_Pixel;
noperspective in vec4 v_NearPoint;
noperspective in vec4 v_FarPoint;
flat in vec3 v_ViewStart;
flat in vec3 v_ViewEnd;
flat in vec2 v_WorldRadius;
flat in vec2 v_StartPixel;
flat in vec2 v_EndPixel;
flat in vec2 v_Radius;

out vec4 fragColor;

vec3 tubeHit() {
    vec3 origin = v_NearPoint.xyz / v_NearPoint.w;
    vec3 ray = normalize(v_FarPoint.xyz / v_FarPoint.w - origin);
    
    vec3 axis = v_ViewEnd - v_ViewStart;
    float axisLength = length(axis);
    vec3 axisDir = axisLength > 0.000001 ? axis / axisLength : vec3(0.0, 0.0, 1.0);
    
    vec3 offset = origin - v_ViewStart;
    vec3 rayPerp = ray - axisDir * dot(ray, axisDir);
    vec3 offsetPerp = offset - axisDir * dot(offset, axisDir);
    float a = dot(rayPerp, rayPerp);
    
    float hit = 0.0;
    float along = -1.0;
    if (a > 0.00000001) {
        float b = dot(rayPerp, offsetPerp);
        float nearest = dot(offset - ray * (b / a), axisDir) / max(axisLength, 0.000001);
        float radius = mix(v_WorldRadius.x, v_WorldRadius.y, clamp(nearest, 0.0, 1.0));
        float distSq = dot(offsetPerp, offsetPerp) - b * b / a;
        hit = -b / a - sqrt(max(radius * radius - distSq, 0.0) / a);
        along = dot(offset + ray * hit, axisDir);
    } else if (dot(v_ViewEnd - origin, ray) < dot(v_ViewStart - origin, ray)) {
        along = axisLength + 1.0;
    }
    
    if (along < 0.0 || along > axisLength) {
        bool atEnd = along > axisLength;
        vec3 capOffset = origin - (atEnd ? v_ViewEnd : v_ViewStart);
        float capRadius = atEnd ? v_WorldRadius.y : v_WorldRadius.x;
        float b = dot(ray, capOffset);
        hit = -b - sqrt(max(capRadius * capRadius - (dot(capOffset, capOffset) - b * b), 0.0));
    }
    
    return origin + ray * max(hit, 0.0);
}

void main() {
    float radiusStart = max(v_Radius.x, 0.5);
    float radiusEnd = max(v_Radius.y, 0.5);
    
    vec2 p = v_Pixel - v_StartPixel;
    vec2 axis = v_EndPixel - v_StartPixel;
    float h = dot(axis, axis);
    float b = radiusStart - radiusEnd;
    
    float sdf;
    float t;
    if (h <= b * b + 0.000001) {
        sdf = min(length(p) - radiusStart, length(p - axis) - radiusEnd);
        t = radiusEnd > radiusStart ? 1.0 : 0.0;
    } else {
        vec2 q = vec2(abs(dot(p, vec2(axis.y, -axis.x))), dot(p, axis)) / h;
        vec2 c = vec2(sqrt(h - b * b), b);
        float k = c.x * q.y - c.y * q.x;
        if (k < 0.0) sdf = length(p) - radiusStart;
        else if (k > c.x) sdf = length(p - axis) - radiusEnd;
        else sdf = dot(c, q) - radiusStart;
        t = clamp(q.y, 0.0, 1.0);
    }
    
    float thinScale = mix(min(v_Radius.x * 2.0, 1.0), min(v_Radius.y * 2.0, 1.0), t);
    float alpha = clamp(0.5 - sdf, 0.0, 1.0) * thinScale;
    
    vec4 clip = ProjMat * vec4(tubeHit(), 1.0);
    gl_FragDepth = (gl_DepthRange.diff * clip.z / clip.w + gl_DepthRange.near + gl_DepthRange.far) * 0.5;
    
    if (alpha < 0.004) {
        discard;
    }
    
    vec4 color = v_Color * ColorModulator;
    color.a *= alpha;
    
    fragColor = color;
}
