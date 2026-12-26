/*
 * Copyright (c) 2018, Adam <Adam@sigterm.info>
 * Copyright (c) 2023, Hooder <ahooder@protonmail.com>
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

#include SHADER_STORAGE_BUFFERS

#if SHADER_STORAGE_BUFFERS
    #extension GL_ARB_shader_storage_buffer_object : enable
    #extension GL_ARB_shading_language_420pack : enable
#endif

#include FACE_INDICES_SSBO_BINDING
#include TEXTURE_FACES_SSBO_BINDING
#include MODEL_DATA_SSBO_BINDING

#include <uniforms/global.glsl>
#include <uniforms/world_views.glsl>
#include <uniforms/materials.glsl>
#include <uniforms/model_data.glsl>
#include <uniforms/texture_faces.glsl>
#include <uniforms/displacement.glsl>

#include <utils/constants.glsl>
#include <utils/wind_character_displacement.glsl>
#include <utils/misc.glsl>

layout (location = 0) in vec3 vPosition;

#if ZONE_RENDERER
    layout (location = 1) in vec2 vUv;
    layout (location = 2) in ivec2 vNormalOct;
    layout (location = 3) in int vModelIdx;
    layout (location = 6) in int vWorldViewId;
    layout (location = 7) in ivec2 vSceneBase;
    #if DITHER_FADE
        layout (location = 8) in float vFade;
    #endif

#if !TERRAIN_ONLY_PASS
    #if SHADOW_MODE == SHADOW_MODE_DETAILED
        out vec4 fUvw;
        flat out int fMaterialData;
    #endif

    #if SHADOW_TRANSPARENCY
        out float fOpacity;
    #endif
#endif

    void main() {
        vec3 worldNormal = decodeOct16(vNormalOct);

        int worldViewIdx = vWorldViewId;
        vec3 sceneOffset = vec3(vSceneBase.x, 0, vSceneBase.y);

        bool windingReversed = false;

        #if TERRAIN_ONLY_PASS
            // Terrain is always static geometry, so its face data is read through the faceIndices buffer
            int vPackedTextureFace = getPackedTextureFace(gl_VertexID / 3);
            windingReversed = isFaceWindingReversed(vPackedTextureFace);
            bool isShadowDisabled = false;
        #else
            int vertex = gl_VertexID % 3;
            int modelIdx = vModelIdx;
            // Dynamic models pack face data in lockstep with the vertex buffer and have no faceIndices buffer
            bool dynamicFace = modelIdx > 0 && isModelDynamic(getModelData(modelIdx));

            int alphaBiasHsl;
            int materialData;
            if (dynamicFace) {
                ModelFaceData faceData = getModelFaceData(getDynamicFaceOffset(gl_VertexID));
                alphaBiasHsl = faceData.AlphaBiasHsl[vertex];
                materialData = faceData.MaterialData;
            } else {
                int vPackedTextureFace = getPackedTextureFace(gl_VertexID / 3);
                if (isFaceWindingReversed(vPackedTextureFace))
                    vertex = 2 - vertex;

                if (isModelFace(vPackedTextureFace)) {
                    ModelFaceData faceData = getModelFaceData(getFaceOffset(vPackedTextureFace));
                    alphaBiasHsl = faceData.AlphaBiasHsl[vertex];
                    materialData = faceData.MaterialData;
                } else {
                    StaticFaceData faceData = getStaticFaceData(getFaceOffset(vPackedTextureFace));
                    alphaBiasHsl = faceData.AlphaBiasHsl[vertex];
                    materialData = faceData.MaterialData[vertex];
                }
            }

            float opacity = 1 - (alphaBiasHsl >> 24 & 0xFF) / float(0xFF);

            #if DITHER_FADE
                float fade = vFade;
            #endif

            ModelData modelData;
            if (modelIdx > 0) {
                modelData = getModelData(modelIdx);
                #if DITHER_FADE
                    fade = max(modelData.fade, fade);
                #endif
                if (isModelDynamic(modelData)) {
                    worldViewIdx = modelData.worldViewIdx;
                    sceneOffset = modelData.position;
                }
            }

            #if DITHER_FADE
                opacity *= saturate(1 - fade);
            #endif

            float opacityThreshold = float(materialData >> MATERIAL_SHADOW_OPACITY_THRESHOLD_SHIFT & 0x3F) / 0x3F;
            if (opacityThreshold == 0)
                opacityThreshold = SHADOW_DEFAULT_OPACITY_THRESHOLD;

            bool isShadowDisabled = opacity <= opacityThreshold;

            Material material = getMaterial(materialData >> MATERIAL_INDEX_SHIFT & MATERIAL_INDEX_MASK);
            #if SHADOW_MODE == SHADOW_MODE_DETAILED
                if (!isShadowDisabled) {
                    fUvw = vec4(vUv, material.colorMap, material.shadowAlphaMap);
                    // Scroll UVs
                    fUvw.xy += material.scrollDuration * uboGlobal.elapsedTime;
                    // Scale from the center
                    fUvw.xy = .5 + (fUvw.xy - .5) * material.textureScale.xy;
                } else {
                    // All outputs must be written for Mac compatibility, even if unused
                    fUvw = vec4(0);
                }
                fMaterialData = materialData;
            #endif

            #if SHADOW_TRANSPARENCY
                fOpacity = opacity;
            #endif
        #endif

        if (!isShadowDisabled && vWorldViewId > 0) {
            ivec4 tint = getWorldViewTint(vWorldViewId);
            isShadowDisabled = tint.w > 0;
        }

        int shouldCastShadow = isShadowDisabled ? 0 : 1;

        vec3 worldPosition = sceneOffset + vPosition;
        #if !TERRAIN_ONLY_PASS
            if (modelIdx > 0 && isDisplacementEnabled(materialData)) {
                ObjectWindSample windSample = computeWindSample(modelData.position, modelData.height);
                worldPosition += applyWindDisplacementVertex(
                    windSample,
                    materialData,
                    float(modelData.height),
                    worldPosition,
                    worldPosition - modelData.position,
                    worldNormal
                );
            }
        #endif

        if (worldViewIdx != -1 && !isShadowDisabled) {
            mat4x3 worldViewProjection = mat4x3(getWorldViewProjection(worldViewIdx));
            worldPosition = worldViewProjection * vec4(worldPosition, 1.0);
        }

        #if TERRAIN_ONLY_PASS
            // Terrain normals previously had magnitude 32767 before octahedral encoding normalized them.
            if (!isShadowDisabled)
                worldPosition += worldNormal * (32767.0 * 0.0002) * (windingReversed ? 1 : -1);
        #endif

        vec4 clipPosition = uboGlobal.lightProjectionMatrix * vec4(worldPosition, shouldCastShadow);
        #if !TERRAIN_ONLY_PASS
            if (getMaterialHasTransparency(material)) // bias face if it has transparency to avoid self-shadowing
                clipPosition.z += SHADOW_TRANSPARENCY_BIAS;
        #endif
        gl_Position = clipPosition;
    }
#else
    layout (location = 1) in vec3 vUv;
    layout (location = 3) in int vAlphaBiasHsl;
    layout (location = 4) in int vMaterialData;
    layout (location = 5) in int vTerrainData;

    #if !TERRAIN_ONLY_PASS
        #if SHADOW_MODE == SHADOW_MODE_DETAILED
            // Pass to geometry shader
            flat out vec3 gPosition;
            flat out vec3 gUv;
            flat out int gMaterialData;
            flat out int gCastShadow;
            flat out int gWorldViewId;
            #if SHADOW_TRANSPARENCY
                flat out float gOpacity;
            #endif
        #else
            #if SHADOW_TRANSPARENCY
                // Pass to fragment shader
                out float fOpacity;
            #endif
        #endif
    #endif

    void main() {
        int waterTypeIndex = vTerrainData >> 3 & 0xFF;
        float opacity = 1 - (vAlphaBiasHsl >> 24 & 0xFF) / float(0xFF);

        float opacityThreshold = float(vMaterialData >> MATERIAL_SHADOW_OPACITY_THRESHOLD_SHIFT & 0x3F) / 0x3F;
        if (opacityThreshold == 0)
            opacityThreshold = SHADOW_DEFAULT_OPACITY_THRESHOLD;

        bool isTransparent = opacity <= opacityThreshold;
        bool isGroundPlaneTile = (vTerrainData & 0xF) == 1; // plane == 0 && isTerrain
        bool isWaterSurfaceOrUnderwaterTile = waterTypeIndex > 0;

        #if TERRAIN_ONLY_PASS
            // Terrain-only pass: only ground plane tiles cast shadows
            bool isShadowDisabled = !isGroundPlaneTile || isWaterSurfaceOrUnderwaterTile;
        #else
            bool isShadowDisabled =
                isGroundPlaneTile ||
                isWaterSurfaceOrUnderwaterTile ||
                isTransparent;
        #endif

        int shouldCastShadow = isShadowDisabled ? 0 : 1;

        #if SHADOW_MODE == SHADOW_MODE_DETAILED && !TERRAIN_ONLY_PASS
            gPosition = vPosition;
            gUv = vUv.xyz;
            gMaterialData = vMaterialData;
            gCastShadow = shouldCastShadow;
            #if SHADOW_TRANSPARENCY
                gOpacity = opacity;
            #endif
        #else
            gl_Position = uboGlobal.lightProjectionMatrix * vec4(vPosition, shouldCastShadow);
            #if SHADOW_TRANSPARENCY && !TERRAIN_ONLY_PASS
                fOpacity = opacity;
            #endif
        #endif
    }
#endif
