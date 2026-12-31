#version 330

uniform sampler2D historyMap;
uniform sampler2D currentMap;
uniform ivec2 shift;
uniform float fade;

out vec4 FragColor;

// Keeps whichever is stronger: this frame's displacement, or the faded displacement from previous frames
void main() {
    ivec2 texel = ivec2(gl_FragCoord.xy);
    vec4 current = texelFetch(currentMap, texel, 0);

    // The window moves in whole texels, so shift the history to keep it aligned with the world
    ivec2 historyTexel = texel + shift;
    vec4 history = vec4(0.0);
    if (all(greaterThanEqual(historyTexel, ivec2(0))) && all(lessThan(historyTexel, textureSize(historyMap, 0))))
        history = texelFetch(historyMap, historyTexel, 0) * fade;

    FragColor = dot(current.xyz, current.xyz) >= dot(history.xyz, history.xyz) ? current : history;
}
