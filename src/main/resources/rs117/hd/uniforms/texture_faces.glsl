#pragma once

#include <utils/shader_storage_reader.glsl>

#define TEXTURE_FACE_IS_WINDING_REVERSED (1 << 31)
#define TEXTURE_FACE_OFFSET_MASK 0x7FFFFFFF

#define PARSER_TARGET_BUFFER textureFaces

SETUP_BUFFER(textureFaces, TEXTURE_FACES_SSBO_BINDING)

struct FaceData {
    ivec3 AlphaBiasHsl;
    ivec3 MaterialData;
    ivec3 TerrainData;
};

bool isFaceWindingReversed(int packedFaceData) {
    return packedFaceData < 0;
}

int getFaceOffset(int packedFaceData) {
    return packedFaceData & TEXTURE_FACE_OFFSET_MASK;
}

// STATIC_FACE_FORMAT
BEGIN_BUFFER_PARSER(getFaceData, FaceData, false)
    READ_IVEC3(AlphaBiasHsl)
    READ_IVEC3(MaterialData)
    READ_IVEC3(TerrainData)
END_BUFFER_PARSER()

#undef PARSER_TARGET_BUFFER
