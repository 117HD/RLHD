#version 330

in vec2 fWorldPos;
flat in vec4 fCharacter;

out vec4 FragColor;

// Outputs displacement per unit of (height * strength), so that results can be accumulated additively
void main() {
    vec2 offset = fWorldPos - fCharacter.xy;
    float offsetLen = length(offset);
    if (offsetLen >= fCharacter.z)
        discard;

    float offsetFrac = 1.0 - offsetLen / fCharacter.z;
    float displacementFrac = offsetFrac * offsetFrac * fCharacter.w;
    vec2 direction = offsetLen > 0.0 ? offset / offsetLen : vec2(0.0);

    vec2 horizontal = direction * (displacementFrac * 0.5 * (1.0 - offsetFrac));
    FragColor = vec4(horizontal.x, displacementFrac * offsetFrac, horizontal.y, 0.0);
}
