#version 450
// One instance = one screen cell. corner = which of the quad's 6 vertices
// (0..1 box), cell = grid position, glyph = atlas tile index, fg/bg = colors.

layout(location = 0) in vec2 corner;
layout(location = 1) in float cellCol;
layout(location = 2) in float cellRow;
layout(location = 3) in float glyph;
layout(location = 4) in vec3 fgColor;
layout(location = 5) in vec3 bgColor;

layout(push_constant) uniform Push {
    vec2 viewport;   // framebuffer size in pixels
    vec2 cellSize;   // cell size in pixels
    vec2 atlasTiles; // atlas cols, rows
} pc;

layout(location = 0) out vec2 uv;
layout(location = 1) out vec3 outFg;
layout(location = 2) out vec3 outBg;

void main() {
    vec2 pos = vec2(cellCol, cellRow) * pc.cellSize + corner * pc.cellSize;
    vec2 ndc = pos / pc.viewport * 2.0 - 1.0;
    gl_Position = vec4(ndc.x, -ndc.y, 0.0, 1.0);

    uint tile = uint(glyph);
    vec2 tileOrigin = vec2(tile % uint(pc.atlasTiles.x), tile / uint(pc.atlasTiles.x));
    uv = (tileOrigin + corner) / pc.atlasTiles;
    outFg = fgColor;
    outBg = bgColor;
}
