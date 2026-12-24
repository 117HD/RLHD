#version 330

#define OIT 1

#include "scene_common.glsl"

#include <utils/oit_common.glsl>
#include <utils/misc.glsl>

#include OIT_MRT_OUTPUTS

uniform sampler2D alphaFirstLastDepth;

in float vViewZ;

void main() {
	vec4 outputColor = shadeFragment();

	if (outputColor.a <= OIT_ALPHA_DISCARD)
		return;

	ivec2 coords = ivec2(gl_FragCoord.xy);
	vec2 depth = texelFetch(alphaFirstLastDepth, coords, 0).rg;
	float depthScale = uboGlobal.drawDistance * TILE_SIZE;
	float firstLayerSample = depth.r * depthScale;
	float farthestLayer = -depth.g * depthScale;
	float z = abs(vViewZ);

	OitBinLayout bins = oitComputeBinLayout(firstLayerSample, farthestLayer, z, OIT_BIN_COUNT);
	// Keep the nearest transparent surface in its own bin. Otherwise a bright
	// near surface and a darker surface behind it can collide in bin 0 and their
	// colors get averaged before compositing, exposing the rear silhouette.
	float frontDepthTolerance = max(1e-4, bins.firstLayer * 1e-6);
	frontDepthTolerance = max(frontDepthTolerance, abs(dFdx(z)) + abs(dFdy(z)));
	bool isFrontLayer = abs(z - bins.firstLayer) <= frontDepthTolerance;
	float remainingDepth = max(1.0, farthestLayer - bins.firstLayer);
	float remainingBinWidth = remainingDepth / float(max(1, OIT_BIN_COUNT - 1));
	int k = isFrontLayer
		? 0
		: 1 + clamp(int(floor((z - bins.firstLayer) / remainingBinWidth)), 0, OIT_BIN_COUNT - 2);
	float bw = 1.0;
	#include OIT_MRT_INIT
	#include OIT_MRT_WRITE
}
