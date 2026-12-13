package mesh;

import java.io.File;

public final class Main {

    private static final int GRID_COLS = 80;
    private static final int GRID_ROWS = 45;
    private static final int KEY_ESC = 256;

    public static void main(String[] args) throws Exception {
        boolean selfTest = false;
        boolean textTest = false;
        boolean probe = false;
        File dumpFile = null;
        File atlasFile = null;
        File shotFile = null;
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
            } else if ("--shot".equals(args[i]) && i + 1 < args.length) {
                shotFile = new File(args[++i]);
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

            World world = World.load("world/map.txt");
            Player player = new Player();
            player.spawn(world);
            TerminalGrid grid = new TerminalGrid(GRID_COLS, GRID_ROWS, atlas);
            Raycaster raycaster = new Raycaster(grid);

            if (shotFile != null) {
                File parent = shotFile.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                for (int i = 0; i < 10; i++) {
                    player.update(window, world, 1f / 60f);
                }
                player.x = 15.5f;
                player.y = 12.5f;
                player.feetZ = world.heightAt(player.x, player.y);
                player.angle = (float) -Math.PI / 2;
                player.pitch = -25f;
                raycaster.render(world, player, 0f);
                for (int i = 0; i < 3; i++) {
                    vk.renderFrame(window, grid);
                }
                vk.waitIdle();
                int[] size = vk.swapchainSize();
                byte[] pixels = vk.readBackFrame(window);
                FrameDump.writePng(pixels, size[0], size[1], shotFile);
                System.out.println("shot: dumped " + size[0] + "x" + size[1] + " to " + shotFile);
                return;
            }

            System.out.println("world: " + world.cols + "x" + world.rows + " from world/map.txt");
            System.out.println("W/S move, A/D or left/right turn, up/down pitch, Space jump, ESC exit");
            long last = System.nanoTime();
            long frames = 0;
            long totalFrames = 0;
            long fpsTimer = last;
            float time = 0f;
            while (!window.shouldClose() && !window.keyPressed(KEY_ESC)) {
                window.pollEvents();
                long now = System.nanoTime();
                float dt = Math.min(0.05f, (now - last) / 1e9f);
                last = now;
                time += dt;
                player.update(window, world, dt);
                if (world.checkReload()) {
                    System.out.println("world reloaded: " + world.cols + "x" + world.rows);
                }
                raycaster.render(world, player, time);
                vk.renderFrame(window, grid);
                frames++;
                totalFrames++;
                if (frameLimit > 0 && totalFrames >= frameLimit) {
                    break;
                }
                if (now - fpsTimer >= 1_000_000_000L) {
                    System.out.println("fps: " + frames);
                    frames = 0;
                    fpsTimer = now;
                }
            }
            System.out.println("loop ended: totalFrames=" + totalFrames
                    + ", shouldClose=" + window.shouldClose());
            vk.waitIdle();
        } finally {
            window.close();
        }
    }

    private Main() {}
}
