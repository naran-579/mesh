package mesh;

import java.io.File;

public final class Main {

    public static void main(String[] args) throws Exception {
        boolean selfTest = false;
        boolean textTest = false;
        boolean probe = false;
        File dumpFile = null;
        File atlasFile = null;
        int frameLimit = 0;
        for (int i = 0; i < args.length; i++) {
            if ("--selftest".equals(args[i]) && i + 1 < args.length) {
                selfTest = true;
                dumpFile = new File(args[++i]);
            } else if ("--probe".equals(args[i])) {
                probe = true;
            } else if ("--atlas".equals(args[i]) && i + 1 < args.length) {
                atlasFile = new File(args[++i]);
            } else if ("--text".equals(args[i]) && i + 1 < args.length) {
                textTest = true;
                dumpFile = new File(args[++i]);
            } else if ("--frames".equals(args[i]) && i + 1 < args.length) {
                frameLimit = Integer.parseInt(args[++i]);
            }
        }

        if (atlasFile != null) {
            FontAtlas atlas = new FontAtlas();
            File parent = atlasFile.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            FrameDump.writePng(atlas.toBGRA(), FontAtlas.ATLAS_W, FontAtlas.ATLAS_H, atlasFile);
            System.out.println("atlas: dumped " + FontAtlas.ATLAS_W + "x" + FontAtlas.ATLAS_H
                    + " to " + atlasFile);
            return;
        }

        if (probe) {
            try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
                java.nio.IntBuffer count = stack.mallocInt(1);
                org.lwjgl.vulkan.VK10.vkEnumerateInstanceExtensionProperties((java.nio.ByteBuffer) null, count, null);
                org.lwjgl.vulkan.VkExtensionProperties.Buffer props =
                        org.lwjgl.vulkan.VkExtensionProperties.calloc(count.get(0), stack);
                org.lwjgl.vulkan.VK10.vkEnumerateInstanceExtensionProperties((java.nio.ByteBuffer) null, count, props);
                System.out.println("instance extensions available:");
                for (int i = 0; i < props.remaining(); i++) {
                    System.out.println("  " + props.get(i).extensionNameString());
                }
            }
            return;
        }

        FontAtlas atlas = new FontAtlas();
        Window window = new Window(1280, 720, "mesh");
        try (VkContext vk = new VkContext(window, atlas)) {
            if (selfTest) {
                for (int i = 0; i < 10; i++) {
                    vk.renderFrame(window);
                }
                vk.waitIdle();
                int[] size = vk.swapchainSize();
                byte[] pixels = vk.readBackFrame(window);
                FrameDump.writePng(pixels, size[0], size[1], dumpFile);
                System.out.println("selftest: dumped " + size[0] + "x" + size[1] + " to " + dumpFile);
                return;
            }

            if (textTest) {
                TerminalGrid grid = new TerminalGrid(80, 45, atlas);
                grid.putText(2, 1, "MESH", Palette.AMBER_NEAR, null);
                grid.putText(2, 2, "the rooftop network", Palette.AMBER_DIM, null);
                grid.putText(2, 4, "juno: i can see your node from here", Palette.JUNO, null);
                grid.putText(2, 6, "you: keep off channel 3", Palette.UI_TEXT, null);
                grid.putText(2, 8, "log: undelivered, undelivered, undelivered", Palette.JUNO, null);
                for (int row = 40; row < 45; row++) {
                    for (int col = 0; col < 80; col++) {
                        grid.setCell(col, row, 0x2591, Palette.WATER_2, -1);
                    }
                }
                for (int i = 0; i < 10; i++) {
                    vk.renderFrame(window, grid);
                }
                vk.waitIdle();
                int[] size = vk.swapchainSize();
                byte[] pixels = vk.readBackFrame(window);
                FrameDump.writePng(pixels, size[0], size[1], dumpFile);
                System.out.println("text: dumped " + size[0] + "x" + size[1] + " to " + dumpFile);
                return;
            }

            long last = System.nanoTime();
            long frames = 0;
            long totalFrames = 0;
            long fpsTimer = last;
            while (!window.shouldClose() && !window.keyPressed(256)) {
                window.pollEvents();
                vk.renderFrame(window);

                last = System.nanoTime();
                frames++;
                totalFrames++;
                if (frameLimit > 0 && totalFrames >= frameLimit) {
                    break;
                }
                if (last - fpsTimer >= 1_000_000_000L) {
                    System.out.println("fps: " + frames);
                    frames = 0;
                    fpsTimer = last;
                }
            }
            System.out.println("loop ended: totalFrames=" + totalFrames + ", shouldClose=" + window.shouldClose());
            vk.waitIdle();
        } finally {
            window.close();
        }
    }

    private Main() {}
}
