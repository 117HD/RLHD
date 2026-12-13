#version 330

#include <uniforms/displacement.glsl>

// Per-instance: xy = world position, z = radius, w = strength
layout (location = 0) in vec4 vCharacter;

out vec2 fWorldPos;
flat out vec4 fCharacter;

void main() {
    vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
    vec2 worldPos = vCharacter.xy + corner * vCharacter.z;
    vec4 window = uboDisplacement.characterDisplacementWindow;

    fWorldPos = worldPos;
    fCharacter = vCharacter;
    gl_Position = vec4((worldPos - window.xy) * window.z * 2.0 - 1.0, 0.0, 1.0);
}
