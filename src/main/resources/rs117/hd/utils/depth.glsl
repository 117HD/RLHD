#pragma once

#include <uniforms/global.glsl>
#include <utils/gather.glsl>

// Helpers for reconstructing positions from the reverse-Z scene depth buffer.
// View space looks down +Z, so distances are taken as absolute values.

vec3 reconstructWorldPos(ivec2 pixel, float depth) {
    vec2 ndcXY = (vec2(pixel) + 0.5) / vec2(uboGlobal.sceneResolution) * 2.0 - 1.0;
    vec4 worldPos = uboGlobal.invProjectionMatrix * vec4(ndcXY, depth * 2.0 - 1.0, 1.0);
    return worldPos.xyz / worldPos.w;
}

vec3 reconstructViewPos(ivec2 pixel, float depth) {
    return (uboGlobal.viewMatrix * vec4(reconstructWorldPos(pixel, depth), 1.0)).xyz;
}

float worldToViewDepth(vec3 worldPos) {
    return abs((uboGlobal.viewMatrix * vec4(worldPos, 1.0)).z);
}

float reconstructViewDepth(ivec2 pixel, float depth) {
    return worldToViewDepth(reconstructWorldPos(pixel, depth));
}

// Reconstructs a camera facing world space normal from the world positions of a pixel and its right, left,
// up & down neighbours. Picks the neighbour closest in depth on each axis, to avoid stretching across silhouettes
vec3 reconstructNormal(vec3 center, vec3 right, vec3 left, vec3 up, vec3 down) {
    float centerZ = worldToViewDepth(center);
    vec3 dx = abs(worldToViewDepth(right) - centerZ) < abs(worldToViewDepth(left) - centerZ) ? right - center : center - left;
    vec3 dy = abs(worldToViewDepth(up) - centerZ) < abs(worldToViewDepth(down) - centerZ) ? up - center : center - down;
    vec3 n = normalize(cross(dx, dy));
    if (dot(n, uboGlobal.cameraPos - center) < 0.0)
        n = -n;
    return n;
}

// Same as above, but reads the neighbouring depths from a depth texture using two gathers
vec3 reconstructNormal(sampler2D depthTexture, ivec2 pixel, vec3 center) {
    vec4 upRight = gatherTexels(depthTexture, pixel + 1, 0); // up, (1,1), right, center
    vec4 downLeft = gatherTexels(depthTexture, pixel, 0);    // left, center, down, (-1,-1)
    return reconstructNormal(
        center,
        reconstructWorldPos(pixel + ivec2(1, 0), upRight.z),
        reconstructWorldPos(pixel - ivec2(1, 0), downLeft.x),
        reconstructWorldPos(pixel + ivec2(0, 1), upRight.x),
        reconstructWorldPos(pixel - ivec2(0, 1), downLeft.z)
    );
}
