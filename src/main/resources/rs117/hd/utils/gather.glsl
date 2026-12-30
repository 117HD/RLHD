#pragma once

// Returns the 2x2 texels at corner - 1 .. corner for a single component, in the order (0,1), (1,1), (1,0), (0,0),
// like textureGather. Uses hardware gather when TEXTURE_GATHER is defined as 1, which requires GL_ARB_texture_gather
// to be enabled by the including shader. Multisampled textures can't be gathered
vec4 gatherTexels(sampler2D tex, ivec2 corner, int comp) {
#if TEXTURE_GATHER
    return textureGather(tex, vec2(corner) / vec2(textureSize(tex, 0)), comp);
#else
    ivec2 maxP = textureSize(tex, 0) - 1;
    return vec4(
        texelFetch(tex, clamp(corner + ivec2(-1, 0), ivec2(0), maxP), 0)[comp],
        texelFetch(tex, clamp(corner, ivec2(0), maxP), 0)[comp],
        texelFetch(tex, clamp(corner + ivec2(0, -1), ivec2(0), maxP), 0)[comp],
        texelFetch(tex, clamp(corner + ivec2(-1, -1), ivec2(0), maxP), 0)[comp]
    );
#endif
}
