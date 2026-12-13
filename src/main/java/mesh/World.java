package mesh;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

final class World {

    int cols;
    int rows;
    private float[] height;
    private char[] kind;
    private final Path path;
    private FileTime stamp;

    private World(Path path) {
        this.path = path;
    }

    static World load(String file) {
        World w = new World(Path.of(file));
        w.reload();
        return w;
    }

    private void reload() {
        try {
            List<String> lines = Files.readAllLines(path);
            stamp = Files.getLastModifiedTime(path);
            int w = 0;
            for (String line : lines) {
                w = Math.max(w, line.length());
            }
            if (w == 0 || lines.isEmpty()) {
                throw new IllegalStateException("empty map " + path);
            }
            cols = w;
            rows = lines.size();
            height = new float[w * rows];
            kind = new char[w * rows];
            for (int r = 0; r < rows; r++) {
                String line = lines.get(r);
                for (int c = 0; c < line.length(); c++) {
                    height[r * w + c] = decode(line.charAt(c));
                    kind[r * w + c] = line.charAt(c);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("world load failed: " + path + ": " + e, e);
        }
    }

    private static float decode(char ch) {
        if (ch >= '1' && ch <= '9') {
            return ch - '0';
        }
        return 0f;
    }

    boolean checkReload() {
        try {
            FileTime now = Files.getLastModifiedTime(path);
            if (now.equals(stamp)) {
                return false;
            }
            reload();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    float cellHeight(int col, int row) {
        if (col < 0 || col >= cols || row < 0 || row >= rows) {
            return 0f;
        }
        return height[row * cols + col];
    }

    float heightAt(float x, float y) {
        return cellHeight((int) Math.floor(x), (int) Math.floor(y));
    }

    char kindAt(int col, int row) {
        if (col < 0 || col >= cols || row < 0 || row >= rows) {
            return 0;
        }
        return kind[row * cols + col];
    }

    int spawnCol() {
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (height[r * cols + c] >= 1f && nearWater(c, r)) {
                    return c;
                }
            }
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (height[r * cols + c] >= 1f) {
                    return c;
                }
            }
        }
        return cols / 2;
    }

    int spawnRow() {
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (height[r * cols + c] >= 1f && nearWater(c, r)) {
                    return r;
                }
            }
        }
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (height[r * cols + c] >= 1f) {
                    return r;
                }
            }
        }
        return rows / 2;
    }

    private boolean nearWater(int c, int r) {
        return kindAt(c - 1, r) == '~' || kindAt(c + 1, r) == '~'
                || kindAt(c, r - 1) == '~' || kindAt(c, r + 1) == '~';
    }
}