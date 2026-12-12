package mesh;

final class TerminalGrid {

    final int cols;
    final int rows;

    private final int[] glyph;
    private final int[] fg;
    private final int[] bg;

    private final FontAtlas atlas;

    TerminalGrid(int cols, int rows, FontAtlas atlas) {
        this.cols = cols;
        this.rows = rows;
        this.atlas = atlas;
        this.glyph = new int[cols * rows];
        this.fg = new int[cols * rows];
        this.bg = new int[cols * rows];
        java.util.Arrays.fill(bg, -1);
    }

    void setCell(int col, int row, int codepoint, int fg256, int bg256) {
        if (col < 0 || col >= cols || row < 0 || row >= rows) return;
        int i = row * cols + col;
        glyph[i] = atlas.cellOf(codepoint);
        fg[i] = fg256;
        bg[i] = bg256;
    }

    void clear() {
        java.util.Arrays.fill(glyph, 0);
        java.util.Arrays.fill(fg, 0);
        java.util.Arrays.fill(bg, -1);
    }

    void putText(int col, int row, String text, int fg256, Integer bg256) {
        for (int i = 0; i < text.length(); i++) {
            setCell(col + i, row, text.charAt(i), fg256, bg256 == null ? -1 : bg256);
        }
    }

    int glyphAt(int i) { return glyph[i]; }
    int fgAt(int i) { return fg[i]; }
    int bgAt(int i) { return bg[i]; }
}
