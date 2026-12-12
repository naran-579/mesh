package mesh;

import org.lwjgl.BufferUtils;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTruetype;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

final class FontAtlas {

    static final int CELL_W = 16;
    static final int CELL_H = 32;
    static final int GRID = 16;
    static final int ATLAS_W = CELL_W * GRID;
    static final int ATLAS_H = CELL_H * GRID;

    private static final int FONT_PX = 24;

    private static final int MIDDLE_DOT = 0x00B7;
    private static final int SHADE_25 = 0x2591;
    private static final int SHADE_50 = 0x2592;
    private static final int SHADE_75 = 0x2593;
    private static final int SHADE_FULL = 0x2588;

    private static final int[] CODEPOINTS = buildCodepoints();

    private static int[] buildCodepoints() {
        int[] cps = new int[95 + 5];
        int i = 0;
        for (int cp = 32; cp <= 126; cp++) cps[i++] = cp;
        cps[i++] = MIDDLE_DOT;
        cps[i++] = SHADE_25;
        cps[i++] = SHADE_50;
        cps[i++] = SHADE_75;
        cps[i++] = SHADE_FULL;
        return cps;
    }

    final byte[] alpha = new byte[ATLAS_W * ATLAS_H];
    private final Map<Integer, Integer> cellOf = new HashMap<>();

    FontAtlas() {
        try {
            Path fontPath = Path.of("/System/Library/Fonts/Menlo.ttc");
            byte[] bytes = Files.readAllBytes(fontPath);
            ByteBuffer font = BufferUtils.createByteBuffer(bytes.length);
            font.put(bytes).flip();

            STBTTFontinfo info = STBTTFontinfo.calloc();
            int ttcIndex = STBTruetype.stbtt_GetFontOffsetForIndex(font, 0);
            if (!STBTruetype.stbtt_InitFont(info, font, ttcIndex)) {
                throw new IllegalStateException("stbtt_InitFont failed on " + fontPath);
            }

            float scale = STBTruetype.stbtt_ScaleForPixelHeight(info, FONT_PX);
            int[] ascent = new int[1];
            int[] descent = new int[1];
            int[] lineGap = new int[1];
            STBTruetype.stbtt_GetFontVMetrics(info, ascent, descent, lineGap);
            int baselineOffset = CELL_H / 2 + Math.round(ascent[0] * scale / 2.0f);

            for (int cell = 0; cell < CODEPOINTS.length; cell++) {
                int cp = CODEPOINTS[cell];
                cellOf.put(cp, cell);

                int[] x0 = new int[1], y0 = new int[1], x1 = new int[1], y1 = new int[1];
                STBTruetype.stbtt_GetCodepointBitmapBox(info, cp, scale, scale, x0, y0, x1, y1);
                int w = x1[0] - x0[0];
                int h = y1[0] - y0[0];
                if (w <= 0 || h <= 0) continue;

                IntBuffer bmpW = BufferUtils.createIntBuffer(1);
                IntBuffer bmpH = BufferUtils.createIntBuffer(1);
                IntBuffer bmpX = BufferUtils.createIntBuffer(1);
                IntBuffer bmpY = BufferUtils.createIntBuffer(1);
                ByteBuffer bmp = STBTruetype.stbtt_GetCodepointBitmap(info, scale, scale, cp, bmpW, bmpH, bmpX, bmpY);
                w = bmpW.get(0);
                h = bmpH.get(0);
                int cellX = (cell % GRID) * CELL_W;
                int cellY = (cell / GRID) * CELL_H;
                int originX = cellX + (CELL_W - w) / 2;
                int originY = cellY + baselineOffset + y0[0];

                for (int row = 0; row < h; row++) {
                    int py = originY + row;
                    if (py < 0 || py >= ATLAS_H) continue;
                    for (int col = 0; col < w; col++) {
                        int px = originX + col;
                        if (px < 0 || px >= ATLAS_W) continue;
                        int a = bmp.get(row * w + col) & 0xFF;
                        if (a > 0) {
                            int best = alpha[py * ATLAS_W + px] & 0xFF;
                            if (a > best) alpha[py * ATLAS_W + px] = (byte) a;
                        }
                    }
                }
                STBTruetype.stbtt_FreeBitmap(bmp);
            }
            info.free();
        } catch (Exception e) {
            throw new IllegalStateException("FontAtlas failed: " + e, e);
        }
    }

    int cellOf(int codepoint) {
        return cellOf.getOrDefault(codepoint, -1);
    }

    byte[] toBGRA() {
        byte[] bgra = new byte[ATLAS_W * ATLAS_H * 4];
        for (int i = 0; i < ATLAS_W * ATLAS_H; i++) {
            byte v = alpha[i];
            bgra[i * 4] = v;
            bgra[i * 4 + 1] = v;
            bgra[i * 4 + 2] = v;
            bgra[i * 4 + 3] = (byte) 255;
        }
        return bgra;
    }
}
