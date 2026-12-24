#version 330

// The occlusion pass is a horizon based ambient occlusion (HBAO) implementation, after
// "Image-Space Horizon-Based Ambient Occlusion", Bavoil et al., NVIDIA

#include SSAO_BLUR
#include SSAO_RESOLUTION_DIVISOR
#include SSAO_QUALITY
#include TEXTURE_GATHER

#if TEXTURE_GATHER
    #extension GL_ARB_texture_gather : enable
    #extension GL_ARB_gpu_shader5 : enable
#endif

#include <uniforms/global.glsl>
#include <utils/constants.glsl>
#include <utils/depth.glsl>
#include <utils/misc.glsl>

// A resolved copy of the scene depth, with players added
uniform sampler2D sceneDepthTexture;

#if SSAO_BLUR
    uniform sampler2D ssaoTexture;
#endif

#if SSAO_BLUR
    out float result;
#else
    out vec2 result; // occlusion, view depth. Rendered at SSAO resolution
#endif

// Tuning. The radius is in world units, where a tile is 128
const float SSAO_ANGLE_BIAS = 0.05;            // sin of the elevation below which occluders are ignored, hides tessellation artifacts
const float SSAO_UPWARD_SURFACE_BIAS = 0.5;
const float SSAO_UPWARD_NORMAL_THRESHOLD = -0.4;
const float SSAO_UPWARD_BIAS_TRANSITION = 0.2;
const float SSAO_BLUR_FALLOFF = 0.35;         // higher weights the center of the blur window more
const float SSAO_MIN_VISIBILITY = 0.03;
const float SSAO_GOLDEN_RATIO = 0.6180339887;
#if SSAO_QUALITY == 1
    // Low: half resolution
    const int SSAO_DIRECTIONS = 4;
    const int SSAO_STEPS = 3;
    const float SSAO_RADIUS = 96.0;
    const float SSAO_FINAL_POWER = 1.2;
    const float SSAO_BLUR_DEPTH_THRESHOLD = 32.0;
#elif SSAO_QUALITY == 2
    // Medium: full resolution
    const int SSAO_DIRECTIONS = 6;
    const int SSAO_STEPS = 4;
    const float SSAO_RADIUS = 80.0;
    const float SSAO_FINAL_POWER = 1.3;
    const float SSAO_BLUR_DEPTH_THRESHOLD = 16.0;
#else
    // High: full resolution with more directions and steps
    const int SSAO_DIRECTIONS = 8;
    const int SSAO_STEPS = 8;
    const float SSAO_RADIUS = 64.0;
    const float SSAO_FINAL_POWER = 1.4;
    const float SSAO_BLUR_DEPTH_THRESHOLD = 8.0;
#endif

// Limits the screen space footprint of the radius, in full resolution pixels, so close up surfaces stay cheap
const float SSAO_MAX_RADIUS_PIXELS = 96.0;
// Offsets below this many pixels would only sample the center pixel
const float SSAO_PIXEL_TOO_CLOSE = 1.3;

float fetchDepth(ivec2 p) {
    ivec2 size = ivec2(uboGlobal.sceneResolution);
    return texelFetch(sceneDepthTexture, clamp(p, ivec2(0), size - 1), 0).r;
}

#if SSAO_BLUR

// Depth-aware blur and upsample of the occlusion. The 4x4 window matches the
// 4x4 rotation pattern of the occlusion pass
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float centerDepth = fetchDepth(pixel);
    if (centerDepth <= 0.0) {
        result = 1.0;
        return;
    }
    float centerZ = reconstructViewDepth(pixel, centerDepth);

    ivec2 halfSize = textureSize(ssaoTexture, 0);
    ivec2 halfPixel = pixel / SSAO_RESOLUTION_DIVISOR;
    ivec2 cellPosition = pixel % SSAO_RESOLUTION_DIVISOR;
    // Shift the even-sized window toward the full-resolution sample's half of its cell.
    ivec2 windowShift = ivec2(
        cellPosition.x * 2 >= SSAO_RESOLUTION_DIVISOR ? 1 : 0,
        cellPosition.y * 2 >= SSAO_RESOLUTION_DIVISOR ? 1 : 0
    );
    float sum = 0.0;
    float weightSum = 0.0;
    // Four 2x2 gathers cover the 4x4 window. Gather returns texels in the order (0,1), (1,1), (1,0), (0,0)
    const ivec2 gatherLane[4] = ivec2[](ivec2(0, 1), ivec2(1, 1), ivec2(1, 0), ivec2(0, 0));
    for (int by = -2; by < 2; by += 2) {
        for (int bx = -2; bx < 2; bx += 2) {
            ivec2 base = halfPixel + windowShift + ivec2(bx, by);
            vec4 occlusion = gatherTexels(ssaoTexture, base + 1, 0);
            vec4 viewDepth = gatherTexels(ssaoTexture, base + 1, 1);
            for (int i = 0; i < 4; i++) {
                ivec2 p = base + gatherLane[i];
                if (any(lessThan(p, ivec2(0))) || any(greaterThanEqual(p, halfSize)))
                    continue;
                if (viewDepth[i] <= 0.0 || abs(viewDepth[i] - centerZ) > SSAO_BLUR_DEPTH_THRESHOLD)
                    continue;
                // Favour nearby texels to keep contact shadows crisp
                // Weight relative to the full-resolution pixel's position within its SSAO cell.
                vec2 offset = vec2(p) + 0.5 - (vec2(pixel) + 0.5) / float(SSAO_RESOLUTION_DIVISOR);
                float weight = 1.0 / (1.0 + SSAO_BLUR_FALLOFF * dot(offset, offset));
                sum += occlusion[i] * weight;
                weightSum += weight;
            }
        }
    }
    result = weightSum > 0.0 ? sum / weightSum : 1.0;
}

#else

// Elevation of the sample above the tangent plane, attenuated with distance
// Returns sin(elevation) in x and the distance attenuation in y
vec2 sampleHorizon(ivec2 sp, vec3 pos, vec3 normal, float invRadius) {
    if (any(lessThan(sp, ivec2(0))) || any(greaterThanEqual(sp, ivec2(uboGlobal.sceneResolution))))
        return vec2(0.0);
    float sceneDepth = texelFetch(sceneDepthTexture, sp, 0).r;
    if (sceneDepth <= 0.0)
        return vec2(0.0); // sky

    vec3 delta = reconstructWorldPos(sp, sceneDepth) - pos;
    float dist = length(delta);
    if (dist <= 1e-4)
        return vec2(0.0);

    float falloff = clamp(1.0 - dist * invRadius, 0.0, 1.0);
    return vec2(dot(normal, delta / dist), falloff * falloff);
}

void main() {
    ivec2 halfPixel = ivec2(gl_FragCoord.xy);
    ivec2 pixel = halfPixel * SSAO_RESOLUTION_DIVISOR;
    float depth = fetchDepth(pixel);
    if (depth <= 0.0) {
        result = vec2(1.0, 0.0);
        return;
    }

    vec3 pos = reconstructWorldPos(pixel, depth);
    float posZ = worldToViewDepth(pos);
    vec3 normal = reconstructNormal(sceneDepthTexture, pixel, pos);

    float pixelSize = length(reconstructWorldPos(pixel + ivec2(1, 0), depth) - pos);
    if (pixelSize <= 0.0) {
        result = vec2(1.0, posZ);
        return;
    }

    float effectRadius = min(SSAO_RADIUS, SSAO_MAX_RADIUS_PIXELS * pixelSize);
    float screenspaceRadius = effectRadius / pixelSize;
    if (screenspaceRadius < SSAO_PIXEL_TOO_CLOSE) {
        result = vec2(1.0, posZ);
        return;
    }
    float invRadius = 1.0 / effectRadius;
    float stepPixels = screenspaceRadius / float(SSAO_STEPS);

    // 4x4 noise patterns for the direction rotation and step jitter, removed again by the blur pass
    float noiseDir = bayer4x4(halfPixel, ivec2(0));
    float noiseStep = bayer4x4(halfPixel, ivec2(1, 2));

    // World up is -Y. Fade the floor-specific bias in to avoid a hard normal threshold.
    float upwardWeight = 1.0 - smoothstep(
        SSAO_UPWARD_NORMAL_THRESHOLD - SSAO_UPWARD_BIAS_TRANSITION,
        SSAO_UPWARD_NORMAL_THRESHOLD + SSAO_UPWARD_BIAS_TRANSITION,
        normal.y
    );
    float initialHorizon = mix(SSAO_ANGLE_BIAS, SSAO_UPWARD_SURFACE_BIAS, upwardWeight);

    float occlusion = 0.0;
    for (int dirIdx = 0; dirIdx < SSAO_DIRECTIONS; dirIdx++) {
        float angle = (float(dirIdx) + noiseDir) / float(SSAO_DIRECTIONS) * 2.0 * PI;
        vec2 dir = vec2(cos(angle), sin(angle));

        float horizon = initialHorizon;

        for (int stepIdx = 0; stepIdx < SSAO_STEPS; stepIdx++) {
            float jitter = fract(noiseStep + float(dirIdx * SSAO_STEPS + stepIdx) * SSAO_GOLDEN_RATIO);
            float dist = (float(stepIdx) + jitter) * stepPixels + SSAO_PIXEL_TOO_CLOSE;
            ivec2 sp = pixel + ivec2(round(dir * dist));

            vec2 h = sampleHorizon(sp, pos, normal, invRadius);
            if (h.x > horizon) {
                occlusion += (h.x - horizon) * h.y;
                horizon = h.x;
            }
        }
    }

    float visibility = pow(clamp(1.0 - occlusion / float(SSAO_DIRECTIONS) * AO_STRENGTH,
        0.0, 1.0), SSAO_FINAL_POWER);
    visibility = max(visibility, SSAO_MIN_VISIBILITY); // disallow total occlusion
    result = vec2(visibility, posZ);
}

#endif
