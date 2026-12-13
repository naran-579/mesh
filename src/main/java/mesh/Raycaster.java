package mesh;

final class Raycaster {

    private static final String RAMP = " .:-=+*#%@";
    private static final float FOV = 0.66f;
    private static final float MAX_DIST = 64f;

    private final TerminalGrid grid;
    private final float focal;

    Raycaster(TerminalGrid grid) {
        this.grid = grid;
        this.focal = grid.rows;
    }

    void render(World world, Player player, float time) {
        grid.clear();
        int cols = grid.cols;
        int rows = grid.rows;
        float eye = player.eyeZ();
        float dirX = (float) Math.cos(player.angle);
        float dirY = (float) Math.sin(player.angle);
        float planeX = -dirY * FOV;
        float planeY = dirX * FOV;
        float horizon = rows / 2f + (float) (Math.tan(Math.toRadians(player.pitch)) * focal);

        for (int col = 0; col < cols; col++) {
            float camX = 2f * col / (cols - 1) - 1f;
            float rayX = dirX + planeX * camX;
            float rayY = dirY + planeY * camX;
            float deltaX = rayX == 0f ? 1e30f : Math.abs(1f / rayX);
            float deltaY = rayY == 0f ? 1e30f : Math.abs(1f / rayY);
            int baseX = (int) Math.floor(player.x);
            int baseY = (int) Math.floor(player.y);
            int stepX = rayX < 0f ? -1 : 1;
            int stepY = rayY < 0f ? -1 : 1;
            float sideX = rayX < 0f ? (player.x - baseX) * deltaX : (baseX + 1f - player.x) * deltaX;
            float sideY = rayY < 0f ? (player.y - baseY) * deltaY : (baseY + 1f - player.y) * deltaY;

            for (int row = 0; row < rows; row++) {
                float dy = row + 0.5f - horizon;
                if (dy <= 0f) {
                    continue;
                }
                float slope = dy / focal;
                float flat = eye / slope;
                int cx = baseX;
                int cy = baseY;
                float sx = sideX;
                float sy = sideY;
                int guard = 0;
                while (guard++ < 200) {
                    float dIn;
                    if (sx < sy) {
                        dIn = sx;
                        sx += deltaX;
                        cx += stepX;
                    } else {
                        dIn = sy;
                        sy += deltaY;
                        cy += stepY;
                    }
                    if (dIn > MAX_DIST) {
                        break;
                    }
                    if (dIn >= flat) {
                        float fx = player.x + rayX * flat;
                        float fy = player.y + rayY * flat;
                        char kind = world.kindAt((int) Math.floor(fx), (int) Math.floor(fy));
                        if (kind != 0) {
                            drawSurface(col, row, kind, 0f, flat, false, time);
                        }
                        break;
                    }
                    if (cx < 0 || cx >= world.cols || cy < 0 || cy >= world.rows) {
                        break;
                    }
                    float h = world.cellHeight(cx, cy);
                    if (h <= 0f) {
                        continue;
                    }
                    float rayZ = eye - slope * dIn;
                    float dHit;
                    boolean face;
                    if (rayZ <= h) {
                        dHit = dIn;
                        face = true;
                    } else {
                        float dOut = Math.min(sx, sy);
                        if (eye - slope * dOut > h) {
                            continue;
                        }
                        dHit = (eye - h) / slope;
                        face = false;
                    }
                    drawSurface(col, row, world.kindAt(cx, cy), h, dHit, face, time);
                    break;
                }
            }
        }
    }

    private void drawSurface(int col, int row, char kind, float h, float d, boolean face, float time) {
        int glyph;
        int fg;
        int bg;
        int rampIdx = 9 - Math.min(8, (int) (d * 0.7f));
        if (h > 0f) {
            glyph = RAMP.charAt(rampIdx);
            fg = d < 4f ? Palette.AMBER_NEAR : d < 8f ? Palette.AMBER_MID : d < 14f ? Palette.AMBER_FAR : Palette.AMBER_DIM;
            bg = face ? 17 : 18;
        } else if (kind == '~') {
            glyph = ((int) (d * 4f) + (int) (time * 2f) + row) % 5 == 0 ? '-' : '~';
            fg = d < 6f ? Palette.WATER_1 : d < 14f ? Palette.WATER_2 : Palette.WATER_3;
            bg = Palette.WATER_4;
        } else {
            glyph = '.';
            fg = d < 6f ? 243 : d < 14f ? 240 : 237;
            bg = -1;
        }
        grid.setCell(col, row, glyph, fg, bg);
    }
}
