package mesh;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.system.MemoryUtil.NULL;

final class Window implements AutoCloseable {

    final long handle;
    private final int width;
    private final int height;

    Window(int width, int height, String title) {
        this.width = width;
        this.height = height;

        GLFWErrorCallback.createPrint(System.err).set();
        if (!glfwInit()) {
            throw new IllegalStateException("glfwInit failed");
        }

        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_TRUE);
        glfwWindowHint(GLFW_RESIZABLE, GLFW_TRUE);
        glfwWindowHint(GLFW_CLIENT_API, GLFW_NO_API);

        handle = glfwCreateWindow(width, height, title, NULL, NULL);
        if (handle == NULL) {
            throw new IllegalStateException("glfwCreateWindow failed");
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            long monitor = glfwGetPrimaryMonitor();
            if (monitor != NULL) {
                GLFWVidMode mode = glfwGetVideoMode(monitor);
                if (mode != null) {
                    IntBuffer w = stack.mallocInt(1);
                    IntBuffer h = stack.mallocInt(1);
                    glfwGetFramebufferSize(handle, w, h);
                    glfwSetWindowPos(handle, (mode.width() - w.get(0)) / 2, (mode.height() - h.get(0)) / 2);
                }
            }
        }
    }

    int[] framebufferSize() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            glfwGetFramebufferSize(handle, w, h);
            return new int[]{w.get(0), h.get(0)};
        }
    }

    boolean shouldClose() {
        return glfwWindowShouldClose(handle);
    }

    boolean keyPressed(int key) {
        return glfwGetKey(handle, key) == GLFW_PRESS;
    }

    void pollEvents() {
        glfwPollEvents();
    }

    @Override
    public void close() {
        glfwDestroyWindow(handle);
        glfwTerminate();
        GLFW.glfwSetErrorCallback(null).free();
    }
}
