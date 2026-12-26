/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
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
#version 330

#define DISPLAY_BASE_COLOR 0
#define DISPLAY_UV 0
#define DISPLAY_NORMAL 0
#define DISPLAY_TANGENT 0
#define DISPLAY_SHADOWS 0
#define DISPLAY_LIGHTING 0

#include <uniforms/global.glsl>
#include <uniforms/sky.glsl>
#include <uniforms/world_views.glsl>
#include <uniforms/materials.glsl>
#include <uniforms/water_types.glsl>
#include <uniforms/displacement.glsl>

#include MATERIAL_CONSTANTS
#include ALLOW_DISCARD
#include WATER_PASS
#include DYNAMIC_MODEL

uniform sampler2DArray textureArray;
uniform sampler2D shadowMap;
#if TERRAIN_SHADOWS
    #if SHADOW_FILTERING == SHADOW_FILTERING_PCSS
        uniform sampler2D terrainShadowMap;
    #else
        uniform sampler2DShadow terrainShadowMap;
    #endif
#endif
uniform usampler2DArray tiledLightingArray;

// general HD settings

flat in int fWorldViewId;
flat in ivec3 fAlphaBiasHsl;
flat in ivec3 fMaterialData;
flat in ivec3 fTerrainData;

#if ZONE_RENDERER && DITHER_FADE
    flat in float fFade;
#endif

#if CENTROID_QUALIFIER
    // Prevent negative components due to MSAA
    centroid in vec3 fTexBlend;
#else
    in vec3 fTexBlend;
#endif

in FragmentData {
    vec3 position;
    vec2 uv;
    vec3 normal;
} IN;

out vec4 FragColor;

vec2 worldUvs(float scale) {
    return -(uboGlobal.sceneBase + IN.position.xz) / (128 * scale);
}

#include <utils/hash.glsl>
#include <utils/constants.glsl>
#include <utils/misc.glsl>
#include <utils/output_transform.glsl>
#include <utils/caustics.glsl>
#include <utils/color_utils.glsl>
#include <utils/normals.glsl>
#include <utils/specular.glsl>
#include <utils/displacement.glsl>
#include <utils/shadows.glsl>
#include <utils/fog.glsl>
#include <utils/wireframe.glsl>
#include <utils/lights.glsl>
#include <utils/void_shader.glsl>

#if DAYLIGHT_CYCLE
    #include <utils/sky.glsl>
#endif

#include <utils/water.glsl>

void main() {
    bool isTerrain = DYNAMIC_MODEL == 0 && (fTerrainData[0] & 1) != 0;
    bool isSquashed = isWorldViewSquashed(fWorldViewId);
    #if LEGACY_BOAT_SILHOUETTES
        isSquashed = false;
    #endif

    vec3 downDir = vec3(0, -1, 0);
    float alphaFrac = 1.0;

    #if ZONE_RENDERER
        float viewZ = 1.0 - gl_FragCoord.z;
        #if DITHER_FADE
            bool ditherFading = fFade > 0.0 || viewZ < uboGlobal.nearPlaneDitherStart + uboGlobal.nearPlaneDitherWidth;
        #else
            bool ditherFading = false;
        #endif
        #if ALLOW_DISCARD && DITHER_FADE
            // Culling is disabled for this program so that dither fading geometry shows its backfaces
            if (viewZ > uboGlobal.nearPlaneDitherStart + uboGlobal.nearPlaneDitherWidth && !gl_FrontFacing)
                discard;
        #endif
    #endif

    #if ZONE_RENDERER && DITHER_FADE
        if (ditherFading) {
            float nearPlaneFade = 1.0 - saturate((viewZ - uboGlobal.nearPlaneDitherStart) / max(uboGlobal.nearPlaneDitherWidth, 0.0001));
            float fadeAmount = mix(nearPlaneFade, fFade, saturate(fFade));
            float threshold = smoothstep(0.0, 1.0, pow(fadeAmount, 1.35));
            float noise = interleavedGradientNoise(gl_FragCoord.xy);

            if (noise < threshold) {
                #if ALLOW_DISCARD
                    discard;
                #else
                    alphaFrac = 0.0;
                #endif
            }
        }
    #endif

    // View & light directions are from the fragment to the camera/light
    vec3 viewDir = normalize(uboGlobal.cameraPos - IN.position);
    vec3 flatNormal = normalize(cross(dFdx(IN.position), dFdy(IN.position)));

    bool identicalMaterials = !isTerrain || (
        ((fMaterialData[0] ^ fMaterialData[1] | (fMaterialData[0] ^ fMaterialData[2]))
        >> MATERIAL_INDEX_SHIFT & MATERIAL_INDEX_MASK) == 0
    );
    Material material1;
    if (isSquashed) {
        material1 = MAT_NONE;
        identicalMaterials = true;
    } else {
        material1 = getMaterial(fMaterialData[0] >> MATERIAL_INDEX_SHIFT & MATERIAL_INDEX_MASK);
    }
    Material material2 = identicalMaterials ? material1 :
        getMaterial(fMaterialData[1] >> MATERIAL_INDEX_SHIFT & MATERIAL_INDEX_MASK);
    Material material3 = identicalMaterials ? material1 :
        getMaterial(fMaterialData[2] >> MATERIAL_INDEX_SHIFT & MATERIAL_INDEX_MASK);

    // Water data
    int waterDepth1 = fTerrainData[0] >> 11 & 0xFFF;
    int waterDepth2 = fTerrainData[1] >> 11 & 0xFFF;
    int waterDepth3 = fTerrainData[2] >> 11 & 0xFFF;
    float waterDepth =
        waterDepth1 * fTexBlend.x +
        waterDepth2 * fTexBlend.y +
        waterDepth3 * fTexBlend.z;
    int waterTypeIndex = isTerrain ? fTerrainData[0] >> 3 & 0xFF : 0;
    WaterType waterType = getWaterType(waterTypeIndex);

    // set initial texture map ids
    int colorMap1 = material1.colorMap;
    int colorMap2 = material2.colorMap;
    int colorMap3 = material3.colorMap;

    // only use one flowMap map
    int flowMap = material1.flowMap;

    bool isUnderwater = waterDepth != 0;
    #if LEGACY_RENDERER
        bool isWater = waterTypeIndex > 0 && !isUnderwater;
    #else
        const bool isWater = WATER_PASS != 0;
    #endif

    vec4 outputColor = vec4(1);

    #if WATER_PASS
        outputColor = sampleWater(waterTypeIndex, viewDir);
    #else
    #if LEGACY_RENDERER
    if (isWater) {
        outputColor = sampleWater(waterTypeIndex, viewDir);
    } else
    #endif
    {
        vec2 blendedUv = IN.uv;

        float mipBias = 0;
        // Vanilla tree textures rely on UVs being clamped horizontally, which HD doesn't do at the texture level.
        // Instead we manually clamp vanilla textures with transparency here. Including the transparency check
        // allows texture wrapping to work correctly for the mirror shield.
        if ((fMaterialData[0] >> MATERIAL_FLAG_VANILLA_UVS & 1) == 1 && getMaterialHasTransparency(material1))
            blendedUv.x = clamp(blendedUv.x, 0, .984375);

        vec2 uv1 = blendedUv;
        vec2 uv2 = blendedUv;
        vec2 uv3 = blendedUv;

        // Scroll UVs
        uv1 += material1.scrollDuration * uboGlobal.elapsedTime;
        uv2 += material2.scrollDuration * uboGlobal.elapsedTime;
        uv3 += material3.scrollDuration * uboGlobal.elapsedTime;

        // Scale from the center
        uv1 = (uv1 - .5) * material1.textureScale.xy + .5;
        uv2 = (uv2 - .5) * material2.textureScale.xy + .5;
        uv3 = (uv3 - .5) * material3.textureScale.xy + .5;

        // get flowMap map
        vec2 flowMapUv = uv1 - animationFrame(material1.flowMapDuration);
        float flowMapStrength = material1.flowMapStrength;
        if (isUnderwater) {
            // Distort underwater textures
            flowMapUv = worldUvs(1.5) + animationFrame(10 * waterType.duration) * vec2(1, -1);
            flowMapStrength = 0.075;
        }

        vec2 uvFlow = texture(textureArray, vec3(flowMapUv, flowMap)).xy;
        uv1 += uvFlow * flowMapStrength;
        uv2 += uvFlow * flowMapStrength;
        uv3 += uvFlow * flowMapStrength;

        // Set up tangent-space transformation matrix

        vec3 N;
        #if FLAT_SHADING
            N = flatNormal;
        #else
            N = normalize(IN.normal);
        #endif
        if (isSquashed)
            N = vec3(0, -1, 0);

        #if DISPLAY_UV
            FragColor = vec4(fract(uv1 * fTexBlend.x + uv2 * fTexBlend.y + uv3 * fTexBlend.z), 0.0, 1.0);
            if (DISPLAY_UV == 1) // Redundant, for syntax highlighting in IntelliJ
                return;
        #endif

        #if DISPLAY_NORMAL
            FragColor = vec4(N * 0.5 + 0.5, 1.0);
            if (DISPLAY_NORMAL == 1) // Redundant, for syntax highlighting in IntelliJ
                return;
        #endif

        #if DISPLAY_TANGENT
            FragColor = vec4(cotangent_frame(N, IN.position, IN.uv * -1.0)[0] * 0.5 + 0.5, 1.0);
            if (DISPLAY_TANGENT == 1) // Redundant, for syntax highlighting in IntelliJ
                return;
        #endif

        vec3 fragPos = IN.position;
        #if PARALLAX_OCCLUSION_MAPPING
            applyDisplacement(
                fragPos,
                uv1, uv2, uv3,
                material1, material2, material3,
                identicalMaterials,
                fTexBlend,
                flatNormal,
                N,
                viewDir
            );
        #endif

        vec3 hsl1 = unpackRawHsl(fAlphaBiasHsl[0]);
        vec3 hsl2 = unpackRawHsl(fAlphaBiasHsl[1]);
        vec3 hsl3 = unpackRawHsl(fAlphaBiasHsl[2]);

        // Apply entity tint to HSL
        ivec4 tint = getWorldViewTint(fWorldViewId);
        if (tint.w > 0) {
            hsl1 += ((tint.xyz - hsl1) * tint.w) / 128;
            hsl2 += ((tint.xyz - hsl2) * tint.w) / 128;
            hsl3 += ((tint.xyz - hsl3) * tint.w) / 128;
        }

        // get vertex colors
        vec4 baseColor1 = vec4(convertHsl(hsl1), 1 - float(fAlphaBiasHsl[0] >> 24 & 0xff) / 255.);
        vec4 baseColor2 = vec4(convertHsl(hsl2), 1 - float(fAlphaBiasHsl[1] >> 24 & 0xff) / 255.);
        vec4 baseColor3 = vec4(convertHsl(hsl3), 1 - float(fAlphaBiasHsl[2] >> 24 & 0xff) / 255.);

        // Convert to linear RGB
        baseColor1.rgb = srgbToLinear(hslToSrgb(baseColor1.xyz));
        baseColor2.rgb = srgbToLinear(hslToSrgb(baseColor2.xyz));
        baseColor3.rgb = srgbToLinear(hslToSrgb(baseColor3.xyz));

        if (isSquashed)
            baseColor1.rgb = baseColor2.rgb = baseColor3.rgb = baseColor1.rgb * .4;

        #if DISPLAY_BASE_COLOR
        if (DISPLAY_BASE_COLOR == 1) { // Redundant, used for syntax highlighting in IntelliJ
            outputColor = baseColor1 * fTexBlend.x + baseColor2 * fTexBlend.y + baseColor3 * fTexBlend.z;
            outputColor.rgb = linearToSrgb(outputColor.rgb);
            FragColor = outputColor;
            return;
        }
        #endif

        // get diffuse textures
        vec4 texColor1 = colorMap1 == -1 ? vec4(1) : texture(textureArray, vec3(uv1, colorMap1), mipBias);
        vec4 texColor2 = identicalMaterials ? texColor1 :
            colorMap2 == -1 ? vec4(1) : texture(textureArray, vec3(uv2, colorMap2), mipBias);
        vec4 texColor3 = identicalMaterials ? texColor1 :
            colorMap3 == -1 ? vec4(1) : texture(textureArray, vec3(uv3, colorMap3), mipBias);
        texColor1.rgb *= material1.brightness;
        texColor2.rgb *= material2.brightness;
        texColor3.rgb *= material3.brightness;

        ivec3 isOverlay = ivec3(
            fMaterialData[0] >> MATERIAL_FLAG_IS_OVERLAY & 1,
            fMaterialData[1] >> MATERIAL_FLAG_IS_OVERLAY & 1,
            fMaterialData[2] >> MATERIAL_FLAG_IS_OVERLAY & 1
        );
        int overlayCount = isOverlay[0] + isOverlay[1] + isOverlay[2];
        ivec3 isUnderlay = ivec3(1) - isOverlay;
        int underlayCount = isUnderlay[0] + isUnderlay[1] + isUnderlay[2];

        // calculate blend amounts for overlay and underlay vertices
        vec3 underlayBlend = fTexBlend * isUnderlay;
        vec3 overlayBlend = fTexBlend * isOverlay;

        if (underlayCount == 0 || overlayCount == 0) {
            // if a tile has all overlay or underlay vertices,
            // use the default blend

            underlayBlend = fTexBlend;
            overlayBlend = fTexBlend;
        } else {
            // if there's a mix of overlay and underlay vertices,
            // calculate custom blends for each 'layer'

            float underlayBlendMultiplier = 1.0 / (underlayBlend[0] + underlayBlend[1] + underlayBlend[2]);
            // adjust back to 1.0 total
            underlayBlend *= underlayBlendMultiplier;
            underlayBlend = clamp(underlayBlend, 0, 1);

            float overlayBlendMultiplier = 1.0 / (overlayBlend[0] + overlayBlend[1] + overlayBlend[2]);
            // adjust back to 1.0 total
            overlayBlend *= overlayBlendMultiplier;
            overlayBlend = clamp(overlayBlend, 0, 1);
        }

        // get fragment colors by combining vertex colors and texture samples
        vec4 texA = getMaterialShouldOverrideBaseColor(material1) ? texColor1 :
            vec4(texColor1.rgb * baseColor1.rgb, min(texColor1.a, baseColor1.a));
        vec4 texB = getMaterialShouldOverrideBaseColor(material2) ? texColor2 :
            vec4(texColor2.rgb * baseColor2.rgb, min(texColor2.a, baseColor2.a));
        vec4 texC = getMaterialShouldOverrideBaseColor(material3) ? texColor3 :
            vec4(texColor3.rgb * baseColor3.rgb, min(texColor3.a, baseColor3.a));

        // combine fragment colors based on each blend, creating
        // one color for each overlay/underlay 'layer'
        vec4 underlayColor = texA * underlayBlend.x + texB * underlayBlend.y + texC * underlayBlend.z;
        vec4 overlayColor = texA * overlayBlend.x + texB * overlayBlend.y + texC * overlayBlend.z;

        float overlayMix = 0;

        if (overlayCount > 0 && underlayCount > 0) {
            ivec3 isPrimary = isUnderlay;
            bool invert = true;
            if (overlayCount == 1) {
                isPrimary = isOverlay;
                invert = false;
            }

            float result = dot(fTexBlend, isPrimary);
            if (invert)
                result = 1 - result;

            result = clamp(result * 2 - 1, 0, 1);
            overlayMix = result;
        }

        outputColor = mix(underlayColor, overlayColor, overlayMix);

        // normals
        vec3 normals;
        if ((fMaterialData[0] >> MATERIAL_FLAG_UPWARDS_NORMALS & 1) == 1) {
            normals = vec3(0, -1, 0);
        } else {
            mat3 TBN = cotangent_frame(N, IN.position, IN.uv * -1.0);
            vec3 n1 = sampleNormalMap(material1, uv1, TBN);
            if (identicalMaterials) {
                normals = normalize(n1);
            } else {
                vec3 n2 = sampleNormalMap(material2, uv2, TBN);
                vec3 n3 = sampleNormalMap(material3, uv3, TBN);
                normals = normalize(n1 * fTexBlend.x + n2 * fTexBlend.y + n3 * fTexBlend.z);
            }
        }

        float lightDotNormals = dot(normals, uboGlobal.lightDir);
        float downDotNormals = dot(downDir, normals);
        float viewDotNormals = dot(viewDir, normals);

        #if DISABLE_DIRECTIONAL_SHADING
            lightDotNormals = .7;
        #endif

		float shadow = 0;
		if ((fMaterialData[0] >> MATERIAL_FLAG_DISABLE_SHADOW_RECEIVING & 1) == 0) {
			bool applyNormalBias = (fMaterialData[0] >> MATERIAL_FLAG_SHADOW_NORMAL_BIAS & 1) == 1;
			shadow = sampleShadowMap(fragPos, flatNormal, true, applyNormalBias, true);
		}
        float inverseShadow = 1 - shadow;

        #if DISPLAY_SHADOWS
            FragColor = vec4(inverseShadow, inverseShadow, inverseShadow, 1.0);
            if (DISPLAY_SHADOWS == 1) // Redundant, for syntax highlighting in IntelliJ
                return;
        #endif

        // specular
        vec3 vSpecularGloss = vec3(material1.specularGloss, material2.specularGloss, material3.specularGloss);
        vec3 vSpecularStrength = vec3(material1.specularStrength, material2.specularStrength, material3.specularStrength);
        float roughness1 = material1.roughnessMap == -1 ? 1 :
            linearToSrgb(texture(textureArray, vec3(uv1, material1.roughnessMap)).r);
        vSpecularStrength *= vec3(
            roughness1,
            identicalMaterials ? roughness1 :
                material2.roughnessMap == -1 ? 1 : linearToSrgb(texture(textureArray, vec3(uv2, material2.roughnessMap)).r),
            identicalMaterials ? roughness1 :
                material3.roughnessMap == -1 ? 1 : linearToSrgb(texture(textureArray, vec3(uv3, material3.roughnessMap)).r)
        );

        // apply specular highlights to anything semi-transparent
        // this isn't always desirable but adds subtle light reflections to windows, etc.
        if (baseColor1.a + baseColor2.a + baseColor3.a < 2.99) {
            vSpecularGloss = vec3(30);
            vSpecularStrength = vec3(
                clamp((1 - baseColor1.a) * 2, 0, 1),
                clamp((1 - baseColor2.a) * 2, 0, 1),
                clamp((1 - baseColor3.a) * 2, 0, 1)
            );
        }
        float combinedSpecularStrength = dot(vSpecularStrength, fTexBlend);


        // calculate lighting

        // ambient light
        vec3 ambientLightOut = uboGlobal.ambientColor * uboGlobal.ambientStrength;

        float aoFactor = material1.ambientOcclusionMap == -1 ? 1 :
            texture(textureArray, vec3(uv1, material1.ambientOcclusionMap)).r;
        if (!identicalMaterials) {
            aoFactor =
                fTexBlend.x * aoFactor +
                fTexBlend.y * (material2.ambientOcclusionMap == -1 ? 1 :
                    texture(textureArray, vec3(uv2, material2.ambientOcclusionMap)).r) +
                fTexBlend.z * (material3.ambientOcclusionMap == -1 ? 1 :
                    texture(textureArray, vec3(uv3, material3.ambientOcclusionMap)).r);
        }
        ambientLightOut *= aoFactor;

        // directional light
        vec3 dirLightColor = uboGlobal.lightColor * uboGlobal.lightStrength;

        // underwater caustics based on directional light
        if (uboGlobal.underwaterCaustics && uboGlobal.underwaterEnvironment) {
            float scale = 12.8;
            vec2 causticsUv = worldUvs(scale);

            const ivec2 direction = ivec2(1, -1);
            const int driftSpeed = 231;
            vec2 drift = animationFrame(231) * ivec2(1, -2);
            vec2 flow1 = causticsUv + animationFrame(19) * direction + drift;
            vec2 flow2 = causticsUv * 1.25 + animationFrame(37) * -direction + drift;

            vec3 caustics = sampleCaustics(flow1, flow2) * 2;

            vec3 causticsColor = uboGlobal.underwaterCausticsColor * uboGlobal.underwaterCausticsStrength;
            dirLightColor += caustics * causticsColor * lightDotNormals * pow(uboGlobal.lightStrength, 1.5);
        }

        // apply shadows
        dirLightColor *= inverseShadow;

        vec3 lightColor = dirLightColor;
        vec3 lightOut = max(lightDotNormals, 0.0) * lightColor;

        // directional light specular
        vec3 lightReflectDir = reflect(-uboGlobal.lightDir, normals);
        vec3 lightSpecularOut = lightColor * specular(fTexBlend, viewDir, lightReflectDir, vSpecularGloss, vSpecularStrength);

        // point lights
        vec3 pointLightsOut = vec3(0);
        vec3 pointLightsSpecularOut = vec3(0);
        float subsurface = material1.subsurface;
        calculateLighting(IN.position, normals, viewDir, fTexBlend, vSpecularGloss, vSpecularStrength,
            subsurface, pointLightsOut, pointLightsSpecularOut);

        // sky light
        vec3 skyLightColor = uboGlobal.fogColor;
        float skyLightStrength = 0.5;
        float skyDotNormals = downDotNormals;
        vec3 skyLightOut = max(skyDotNormals, 0.0) * skyLightColor * skyLightStrength;


        // lightning
        vec3 lightningColor = vec3(.25, .25, .25);
        float lightningStrength = uboGlobal.lightningBrightness;
        float lightningDotNormals = downDotNormals;
        vec3 lightningOut = max(lightningDotNormals, 0.0) * lightningColor * lightningStrength;

        // Artistic thin-sheet transmission
        vec3 transmissionOut = vec3(0.0);
        if (subsurface > 0.0)
            transmissionOut = dirLightColor * thinSheetTransmission(
                dot(normals, uboGlobal.lightDir), dot(-uboGlobal.lightDir, viewDir), subsurface);

        // underglow
        vec3 underglowOut = uboGlobal.underglowColor * max(normals.y, 0) * uboGlobal.underglowStrength;


        // fresnel reflection
        float baseOpacity = 0.4;
        float fresnel = 1.0 - clamp(viewDotNormals, 0.0, 1.0);
        float finalFresnel = clamp(mix(baseOpacity, 1.0, fresnel * 1.2), 0.0, 1.0);
        vec3 surfaceColor = vec3(0);
        vec3 surfaceColorOut = surfaceColor * max(combinedSpecularStrength, 0.2);


        // apply lighting
        vec3 compositeLight = ambientLightOut + lightOut + lightSpecularOut + skyLightOut + lightningOut +
        underglowOut + pointLightsOut + pointLightsSpecularOut + surfaceColorOut + transmissionOut;

        #if DISPLAY_LIGHTING
            FragColor = vec4(compositeLight, 1.0);
            if (DISPLAY_LIGHTING == 1) // Redundant, for syntax highlighting in IntelliJ
                return;
        #endif

        float unlit = dot(fTexBlend, vec3(
            getMaterialIsUnlit(material1),
            getMaterialIsUnlit(material2),
            getMaterialIsUnlit(material3)
        ));

        #if VANILLA_COLOR_BANDING
            outputColor.rgb = linearToSrgb(outputColor.rgb);
            outputColor.rgb = srgbToHsv(outputColor.rgb);
            outputColor.b = floor(outputColor.b * 127) / 127;
            outputColor.rgb = hsvToSrgb(outputColor.rgb);
            outputColor.rgb = srgbToLinear(outputColor.rgb);
        #endif

        outputColor.rgb *= mix(compositeLight, vec3(1), unlit);

        if (uboGlobal.voidShader && getMaterialIsVoidShader(material1)) {
            float density = material1.textureScale.x;
            vec3 dPdx = dFdx(IN.position);
            vec3 dPdy = dFdy(IN.position);
            outputColor.rgb = sampleVoidShader(IN.position, N, viewDir, dPdx, dPdy, density);
        }

        outputColor.rgb = linearToSrgb(outputColor.rgb);

        if (isUnderwater) {
            sampleUnderwater(outputColor.rgb, waterType, waterDepth, lightDotNormals);
        }
    }
    #endif // WATER_PASS

    #if LEGACY_RENDERER
        vec2 tiledist = abs(floor(IN.position.xz / 128) - floor(uboGlobal.cameraPos.xz / 128));
        float maxDist = max(tiledist.x, tiledist.y);
        if (maxDist > uboGlobal.drawDistance) {
            // Rapidly fade out any geometry that extends beyond the draw distance.
            // This is required if we always draw all underwater terrain.
            outputColor.a *= -256;
        }
    #endif

    #if WIREFRAME
        outputColor.rgb *= wireframeMask();
    #endif

    // apply fog
    if (!isUnderwater) {
        // ground fog
        float distance = distance(IN.position, uboGlobal.cameraPos);
        float closeFadeDistance = 1500;
        float groundFog = 1.0 - clamp((IN.position.y - uboGlobal.groundFogStart) / (uboGlobal.groundFogEnd - uboGlobal.groundFogStart), 0.0, 1.0);
        groundFog = mix(0.0, uboGlobal.groundFogOpacity, groundFog);
        groundFog *= clamp(distance / closeFadeDistance, 0.0, 1.0);
        #if DAYLIGHT_CYCLE
        float nightFogBlend = 0.0;

        // Scale optical depth, with lighter haze at night. Apply before water coverage too.
        if (uboSky.enabled) {
            nightFogBlend = 1.0 - smoothstep(sin(radians(-6.0)), 0.0, uboSky.sunDir.y);
            groundFog = 1.0 - pow(1.0 - clamp(groundFog, 0.0, 1.0), mix(0.88, 0.352, nightFogBlend));
        }
        #endif

        // multiply the visibility of each fog
        float fogAmount = calculateFogAmount(IN.position);
        float combinedFog = 1 - (1 - fogAmount) * (1 - groundFog);

        if (isWater) {
            outputColor.a = combinedFog + outputColor.a * (1 - combinedFog);
        }

        #if DAYLIGHT_CYCLE
        if (uboSky.enabled) {
            if (combinedFog > 1e-4) {
                vec3 fogViewDir = normalize(IN.position - uboGlobal.cameraPos);
                vec3 distanceFogColor = foggedSkyColor(fogViewDir);
                if (groundFog > 1e-4 && fogAmount < 1.0) {
                    // Approximate reduced nighttime color sensitivity without changing luminance.
                    vec3 nightFogColor = mix(uboSky.groundFogLight,
                        vec3(linearSrgbLuminance(uboSky.groundFogLight)), 0.5);
                    // Preserve the regular fog color by day; introduce adapted local
                    // illumination only through civil dusk, from sun altitude 0 to -6 degrees.
                    vec3 groundFogColor = mix(distanceFogColor, nightFogColor, nightFogBlend);
                    outputColor.rgb = linearToSrgb(mix(srgbToLinear(outputColor.rgb), groundFogColor, groundFog));
                }
                // Preserve the scene's existing distance-fog composition. It hides
                // the local haze at the far boundary, matching the sky behind it.
                if (fogAmount > 1e-4)
                    outputColor.rgb = mix(outputColor.rgb, linearToSrgb(distanceFogColor), fogAmount);
            }
        } else
        #endif
        {
            outputColor.rgb = mix(outputColor.rgb, linearToSrgb(uboGlobal.fogColor), combinedFog);
        }
    }

    outputColor.rgb = applyColorAdjustments(outputColor.rgb);
    outputColor.rgb = applyOutputCorrection(outputColor.rgb);
    outputColor.a *= alphaFrac;

    FragColor = outputColor;
}
