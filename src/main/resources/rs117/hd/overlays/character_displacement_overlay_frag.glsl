#version 330

uniform sampler2D characterDisplacementMap;

in vec2 fUv;

out vec4 FragColor;

void main() {
    vec3 d = texture(characterDisplacementMap, fUv).xyz;
    // Horizontal displacement is signed, so remap it to be visible around a mid-grey background
    vec3 c = vec3(d.x * 2.0 + 0.5, d.y, d.z * 2.0 + 0.5);
    FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
