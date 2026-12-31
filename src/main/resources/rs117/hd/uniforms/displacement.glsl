#pragma once

#include <utils/misc.glsl>

layout(std140) uniform UBODisplacement {
    float windDirectionX;
    float windDirectionZ;
    float windStrength;
    float windCeiling;
    float windOffset;

    vec4 displacementWindow;
} uboDisplacement;

#define DISPLACEMENT_TEXTURE
uniform sampler2D displacementTexture;

#define DISPLACEMENT_UBO uboDisplacement
