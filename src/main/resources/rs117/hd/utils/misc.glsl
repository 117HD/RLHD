/*
 * Copyright (c) 2021, 117 <https://twitter.com/117scape>
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
#pragma once

#include <uniforms/global.glsl>

#include <utils/constants.glsl>
#include <utils/color_utils.glsl>
#include <utils/hash.glsl>

float saturate(float value) {
    return clamp(value, 0.0, 1.0);
}

vec2 saturate(vec2 value) {
    return clamp(value, vec2(0.0), vec2(1.0));
}

// Normalized rank from a shifted 4x4 Bayer pattern.
float bayer4x4(ivec2 pixel, ivec2 shift) {
    const int rank[16] = int[16](
         0,  8,  2, 10,
        12,  4, 14,  6,
         3, 11,  1,  9,
        15,  7, 13,  5
    );
    ivec2 shiftedPixel = pixel + shift;
    int index = (shiftedPixel.y & 3) * 4 + (shiftedPixel.x & 3);
    int value = rank[index];
    return (float(value) + 0.5) / 16.0;
}

vec3 saturate(vec3 value) {
    return clamp(value, vec3(0.0), vec3(1.0));
}

vec4 saturate(vec4 value) {
    return clamp(value, vec4(0.0), vec4(1.0));
}

vec3 snap(vec3 position, float gridSpacing) {
    position /= gridSpacing;
    position = round(position);
    position *= gridSpacing;
    return position;
}

vec2 snap(vec2 position, float gridSpacing) {
    return snap(vec3(position.x, 0.0, position.y), gridSpacing).xz;
}

float smooth_step(float edge0, float edge1, float x) {
    float p = clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
    float v = p * p * (3.0 - 2.0 * p); // smoothstep formula
    return v;
}

vec3 safe_normalize(vec3 v) {
    vec3 r = normalize(v);
    r.x = isnan(r.x) ? 0.0 : r.x;
    r.y = isnan(r.y) ? 0.0 : r.y;
    r.z = isnan(r.z) ? 0.0 : r.z;
    return r;
}

float unpackHalfFloat(uint h) {
    uint sign = (h >> 15u) & 0x1u;
    uint exponent = (h >> 10u) & 0x1Fu;
    uint mantissa = h & 0x3FFu;

    uint f32sign = sign << 31u;
    uint f32;

    if (exponent == 0u) {
        if (mantissa == 0u) {
            // Signed zero
            f32 = f32sign;
        } else {
            // Subnormal half -> normalize into float32
            exponent = 127u - 15u + 1u;
            while ((mantissa & 0x400u) == 0u) {
                mantissa <<= 1u;
                exponent -= 1u;
            }
            mantissa &= 0x3FFu; // clear the leading 1 we just normalized out
            f32 = f32sign | (exponent << 23u) | (mantissa << 13u);
        }
    } else if (exponent == 0x1Fu) {
        // Inf / NaN
        f32 = f32sign | 0x7F800000u | (mantissa << 13u);
    } else {
        // Normalized
        uint newExponent = exponent - 15u + 127u;
        f32 = f32sign | (newExponent << 23u) | (mantissa << 13u);
    }

    return uintBitsToFloat(f32);
}

// translates a value from a custom range into 0-1
float translateRange(float rangeStart, float rangeEnd, float value) {
    return (value - rangeStart) / (rangeEnd - rangeStart);
}

// returns a value between 0-1 representing a frame of animation
// based on the length of the animation
float animationFrame(float animationDuration) {
    if (animationDuration == 0)
        return 0.0;
    return mod(uboGlobal.elapsedTime, animationDuration) / animationDuration;
}

vec2 animationFrame(vec2 animationDuration) {
    if (animationDuration == vec2(0))
        return vec2(0);
    return mod(vec2(uboGlobal.elapsedTime), vec2(animationDuration)) / animationDuration;
}

// 2D Noise based on Morgan McGuire @morgan3d, under the BSD license
// https://www.shadertoy.com/view/4dS3Wd
float noise(in vec2 st) {
    vec2 i = floor(st);
    vec2 f = fract(st);

    // Corner values for (0,0), (1,0), (0,1), (1,1)
#if 1
    // Vectorized version
    vec4 p = fract((i.xyxy + vec4(0.0, 0.0, 1.0, 1.0)) * 0.1031);
    vec4 x = p.xzxz;
    vec4 y = p.yyww;
    vec4 s = x * (x + 2.0 * y) + 33.33 * (2.0 * x + y);
    x += s;
    y += s;
    vec4 h = fract((x + y) * x);
#else
    vec4 h = vec4(
        hash12(i),
        hash12(i + vec2(1.0, 0.0)),
        hash12(i + vec2(0.0, 1.0)),
        hash12(i + vec2(1.0, 1.0))
    );
#endif

    // Smooth interpolation
    vec2 u = f * f * (3.0 - 2.0 * f);

    // Bilinear blend
    vec2 m = mix(h.xz, h.yw, u.x);
    return mix(m.x, m.y, u.y);
}

#define POISSON_DISK_LENGTH 16
vec2 getPoissonDisk(int idx) {
    switch(idx) {
        case  0: return vec2(-0.94201624,  -0.39906216);
        case  1: return vec2( 0.94558609,  -0.76890725);
        case  2: return vec2(-0.094184101, -0.92938870);
        case  3: return vec2( 0.34495938,   0.29387760);
        case  4: return vec2(-0.91588581,   0.45771432);
        case  5: return vec2(-0.81544232,  -0.87912464);
        case  6: return vec2(-0.38277543,   0.27676845);
        case  7: return vec2( 0.97484398,   0.75648379);
        case  8: return vec2( 0.44323325,  -0.97511554);
        case  9: return vec2( 0.53742981,  -0.47373420);
        case 10: return vec2(-0.26496911,  -0.41893023);
        case 11: return vec2( 0.79197514,   0.19090188);
        case 12: return vec2(-0.24188840,   0.99706507);
        case 13: return vec2(-0.81409955,   0.91437590);
        case 14: return vec2( 0.19984126,   0.78641367);
        case 15: return vec2( 0.14383161,  -0.14100790);
    }
    return vec2(0);
}

vec3 windowsHdrCorrection(vec3 c) {
    // SDR monitors *usually* apply a gamma 2.2 curve, instead of the piece-wise sRGB curve, leading to the following
    // technically incorrect operation for *most* SDR monitors, producing our *expected* final result (first line).
    // In Windows' SDR-in-HDR implementation however, the piece-wise sRGB EOTF is used, leading to technically correct
    // linear colors before transformation to HDR, but this is *not* the *expected* output. To counteract this, we can
    // transform our output from linear to sRGB, then from gamma 2.2 to linear, effectively replacing Windows' HDR sRGB
    // conversion with our expected gamma 2.2 conversion for SDR content, to within rounding error of the output format.
    // sRGB ----------------------------------> SDR screen gammaToLinear --> expected (although technically incorrect)
    // sRGB ----------------------------------> Windows' HDR srgbToLinear -> linear (technically correct, not expected)
    // sRGB -> linearToSrgb -> gammaToLinear -> Windows' HDR srgbToLinear -> expected (same as the SDR case)
    // https://github.com/clshortfuse/renodx (MIT license)
    return pow(linearToSrgb(c), vec3(2.2));
}

// Inputs are composited linear sRGB colors, including possible tone mapping.
// Reduce the perceptual brightness, keeping the underlying background intact.
vec3 reduceGlare(vec3 color, vec3 background) {
    #if REDUCE_GLARE_INTENSITY
        if (linearSrgbLuminance(color - background) <= 0.0)
            return color;
        color = saturate(color);
        background = saturate(background);
        float baseLuminance = linearSrgbLuminance(background);
        float luminance = linearSrgbLuminance(color);
        if (luminance <= baseLuminance)
            return color;
        float target = srgbToLinear(mix(
            linearToSrgb(baseLuminance),
            linearToSrgb(luminance),
            uboGlobal.glareIntensity)
        );
        float amount = saturate((target - baseLuminance) / max(luminance - baseLuminance, 1e-7));
        return mix(background, color, amount);
    #else
        return color;
    #endif
}

void undoVanillaShading(inout int hsl, vec3 unrotatedNormal) {
    const vec3 LIGHT_DIR_MODEL = vec3(0.57735026, 0.57735026, 0.57735026);
    // subtracts the X lowest lightness levels from the formula.
    // helps keep darker colors appropriately dark
    const int IGNORE_LOW_LIGHTNESS = 3;
    // multiplier applied to vertex' lightness value.
    // results in greater lightening of lighter colors
    const float LIGHTNESS_MULTIPLIER = 3.f;
    // the minimum amount by which each color will be lightened
    const int BASE_LIGHTEN = 10;

    int saturation = hsl >> 7 & 0x7;
    int lightness = hsl & 0x7F;
    float vanillaLightDotNormals = dot(LIGHT_DIR_MODEL, unrotatedNormal);
    if (vanillaLightDotNormals > 0) {
        vanillaLightDotNormals /= length(unrotatedNormal);
        float lighten = max(0, lightness - IGNORE_LOW_LIGHTNESS);
        lightness += int((lighten * LIGHTNESS_MULTIPLIER + BASE_LIGHTEN - lightness) * vanillaLightDotNormals);
    }
    int maxLightness;
    #if LEGACY_GREY_COLORS
        maxLightness = 55;
    #else
        maxLightness = int(127 - 72 * pow(saturation / 7., .05));
    #endif
    lightness = min(lightness, maxLightness);
    hsl &= ~0x7F;
    hsl |= lightness;
}

#if SHADER_TYPE == FRAGMENT_SHADER
    mat3 cotangent_frame(vec3 N, vec3 p, vec2 uv) {
        // get edge vectors of the pixel triangle
        vec3 dpdx = dFdx(p);
        vec3 dpdy = dFdy(p);
        vec2 duvdx = dFdx(uv);
        vec2 duvdy = dFdy(uv);

        // solve the linear system
        vec3 a = cross(dpdy, N);
        vec3 b = cross(N, dpdx);
        vec3 T = a * duvdx.x + b * duvdy.x;
        vec3 B = a * duvdx.y + b * duvdy.y;

        // construct a scale-invariant frame
        float invmax = inversesqrt(max(dot(T, T), dot(B, B)));
        return mat3(T * invmax, B * invmax, N);
    }
#endif

vec4 heatmap(float value, float maxValue) {
    if (value > maxValue)
       return vec4(1.0, 0.0, 1.0, 0.6);
    float level = clamp(value / maxValue, 0.0, 1.0) * HALF_PI;
    return vec4(sin(level), sin(level * 2.0), cos(level), 0.6);
}

float opaqueViewZ(float rawDepth) {
	if (rawDepth <= 0.0)
		return uboGlobal.drawDistance * 128.0;
	vec4 worldPos = uboGlobal.invProjectionMatrix * vec4(0.0, 0.0, rawDepth * 2.0 - 1.0, 1.0);
	worldPos /= worldPos.w;
	return abs((uboGlobal.viewMatrix * worldPos).z);
}
