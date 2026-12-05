#version 330

#moj_import <minecraft:globals.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in vec4 v_Color;
in vec3 v_WorldPos;
in vec3 v_ExpandedPos;
in vec3 v_Normal;
in vec2 v_LocalPos;
flat in vec3 v_LineCenter;
in float v_LineWidth;
in float v_WorldPixelSize;
flat in float v_SegmentLength;
flat in float v_IsStart;
flat in vec4 v_Dash;
flat in vec4 v_Style;
in float v_GlowRadius;
flat in float v_Joined;


out vec4 fragColor;

void main() {
    float projLength = v_LocalPos.y;
    float perpDist = abs(v_LocalPos.x);
    
    bool joined = v_Joined > 0.5;
    float dist3D;
    if (joined) {
        dist3D = perpDist;
    } else if (projLength < 0.0) {
        dist3D = length(v_LocalPos);
    } else if (projLength > v_SegmentLength) {
        dist3D = length(v_LocalPos - vec2(0.0, v_SegmentLength));
    } else {
        dist3D = perpDist;
    }
    
    vec2 dL_dx = dFdx(v_LocalPos);
    vec2 dL_dy = dFdy(v_LocalPos);
    
    vec2 localGrad;
    if (joined) {
        localGrad = vec2(sign(v_LocalPos.x), 0.0);
    } else if (projLength < 0.0) {
        localGrad = normalize(v_LocalPos);
    } else if (projLength > v_SegmentLength) {
        localGrad = normalize(v_LocalPos - vec2(0.0, v_SegmentLength));
    } else {
        localGrad = vec2(sign(v_LocalPos.x), 0.0);
    }
    
    float pixelSize = length(localGrad.x * vec2(dL_dx.x, dL_dy.x) + localGrad.y * vec2(dL_dx.y, dL_dy.y));
    
    float perpPixelSize = length(vec2(dL_dx.x, dL_dy.x));
    
    float screenLineWidth = v_LineWidth / max(perpPixelSize, 0.0001);
    
    float minWidth = perpPixelSize;
    float effectiveRadius = max(v_LineWidth * 0.5, minWidth * 0.5);
    
    float alphaScale = min(screenLineWidth, 1.0);
    
    float sdf = dist3D - effectiveRadius;
    
    float aaWidth = pixelSize;
    bool styled = v_GlowRadius > 0.0 || v_Style.y > 0.0;
    if (styled && !joined && (projLength < 0.0 || projLength > v_SegmentLength)) {
        discard;
    }
    
    float core = (1.0 - smoothstep(-aaWidth, aaWidth, sdf)) * alphaScale;
    
    float pulse = 0.0;
    if (v_Style.y > 0.0) {
        float along = v_Style.w > 0.0 ? clamp(projLength, 0.0, v_SegmentLength) / v_Style.w : 0.0;
        float phase = fract((v_Style.z + along - GameTime * 1200.0) / v_Style.y);
        pulse = phase * phase * phase;
    }
    
    float halo = 0.0;
    if (v_GlowRadius > 0.0) {
        float reach = clamp(1.0 - (perpDist - effectiveRadius) / v_GlowRadius, 0.0, 1.0);
        halo = reach * reach * reach * (0.3 + 0.1 * pulse);
    }
    
    float alpha = max(core, halo);
    
    if (alpha < 0.004) {
        discard;
    }
    
    float dashLength = v_Dash.x;
    float gapLength = v_Dash.y;
    float dashOffset = v_Dash.z;
    float animationSpeed = v_Dash.w;
    
    float longPixelSize = length(vec2(dL_dx.y, dL_dy.y));
    
    if (dashLength > 0.0) {
        float cycleLength = dashLength + gapLength;
        
        float animatedOffset = dashOffset;
        if (animationSpeed != 0.0) {
            animatedOffset -= GameTime * animationSpeed * 1200.0;
        }
        
        float dashPos = projLength + animatedOffset * cycleLength;
        float posInCycle = mod(dashPos, cycleLength);
        
        float dashSdf;
        if (posInCycle > dashLength) {
            float distToGapEnd = cycleLength - posInCycle;
            dashSdf = min(posInCycle - dashLength, distToGapEnd);
        } else {
            float distToDashEnd = dashLength - posInCycle;
            float distFromDashStart = posInCycle;
            dashSdf = -min(distToDashEnd, distFromDashStart);
        }
        
        float dashAlpha = 1.0 - smoothstep(-longPixelSize, longPixelSize, dashSdf);
        
        if (dashAlpha <= 0.0) {
            discard;
        }
        
        alpha *= dashAlpha;
    }
    
    vec4 color = v_Color * ColorModulator;
    if (styled) {
        float hot = 1.0 - smoothstep(0.0, effectiveRadius, dist3D);
        color.rgb = mix(color.rgb, vec3(1.0), clamp(0.22 * hot * step(0.0001, v_GlowRadius) + 0.2 * pulse * core, 0.0, 0.6));
    }
    color.a *= alpha;
    
    fragColor = color;
}
