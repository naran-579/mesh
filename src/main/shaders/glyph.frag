#version 450
// The atlas is a sheet of white glyphs (one coverage value per texel).
// Mix fg over bg by coverage: this is where "characters are pixels".

layout(location = 0) in vec2 uv;
layout(location = 1) in vec3 inFg;
layout(location = 2) in vec3 inBg;

layout(location = 0) out vec4 outColor;

layout(binding = 0) uniform sampler2D atlas;

void main() {
    float coverage = texture(atlas, uv).r;
    outColor = vec4(mix(inBg, inFg, coverage), 1.0);
}
