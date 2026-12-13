#pragma once

#include <utils/misc.glsl>

layout(std140) uniform UBODisplacement {
    float windDirectionX;
    float windDirectionZ;
    float windStrength;
    float windCeiling;
    float windOffset;

    vec4 characterDisplacementWindow;
} uboDisplacement;

#define CHARACTER_DISPLACEMENT_MAP
uniform sampler2D characterDisplacementMap;

#define DISPLACEMENT_UBO uboDisplacement
