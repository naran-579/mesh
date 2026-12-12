package mesh;

final class Palette {

    static final byte[] R = new byte[256];
    static final byte[] G = new byte[256];
    static final byte[] B = new byte[256];

    //Amber vibe
    static final int AMBER_NEAR = 214;
    static final int AMBER_MID = 172;
    static final int AMBER_FAR = 136;
    static final int AMBER_DIM = 94;

    //water (floods)
    static final int WATER_1 = 33;
    static final int WATER_2 = 32;
    static final int WATER_3 = 25;
    static final int WATER_4 = 24;

    //major elements

    static final int JUNO  =15;
    static final int UI_TEXT = 245;

    //backdrop

    static final float[] DUSK_CLEAR = {0.016f, 0.020f, 0.031f};
    static {
        int[][] base = {
                {0, 0 , 0}, {205, 0,0 }, {0, 205, 0}, {205, 205, 0}, {0, 0, 238}, {205, 0, 205}, {0, 205, 205}, {229, 229, 229}, {127, 127, 127}, {255, 0, 0}, {0, 255, 0}, {255, 255, 0}, {92, 92, 255}, {255, 0, 255}, {0, 255, 255}, {255, 255, 255}
        };

        for(int i = 0; i < 16; i++) {
            R[i] = (byte) base[i][0];
            G[i] = (byte) base[i][1];
            B[i] = (byte) base[i][2];
        }

        int[] lv= {0, 95, 135, 175, 215, 255};
        int i =16;
        for(int r = 0; r < 6; r++) {
            for(int g = 0; g < 6; g++) {
                for(int b = 0; b < 6; b++) {
                    R[i] = (byte) lv[r];
                    G[i] = (byte) lv[g];
                    B[i] = (byte) lv[b];
                    i++;
                }
            }
        }

        for(int k = 0; k < 24; k++) {
            int v = 8+k * 10;
            R[232 + k] = (byte) v;
            G[232 + k] = (byte) v;
            B[232 + k] = (byte) v;
        }
    }

    static int[] rgb(int index) {
        return new int[]{R[index] & 0xFF, G[index] & 0xFF, B[index] & 0xFF};
    }

    private Palette() {}
}
