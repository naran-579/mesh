package mesh;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.glfw.GLFWVulkan.glfwCreateWindowSurface;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.EXTMetalSurface.*;
import static org.lwjgl.vulkan.KHRGetPhysicalDeviceProperties2.*;
import static org.lwjgl.vulkan.KHRPortabilitySubset.*;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

final class VkContext implements AutoCloseable {

    private static final float[] DUSK_CLEAR = {0.016f, 0.020f, 0.031f};

    private final VkInstance instance;
    private final VkPhysicalDevice physicalDevice;
    private final VkDevice device;
    private final int queueFamily;
    private final VkQueue queue;

    private final long surface;
    private long swapchain = NULL;
    private int swapchainWidth;
    private int swapchainHeight;
    private long[] swapchainImages;
    private long[] swapchainViews;
    private int swapchainFormat;

    private long commandPool;
    private VkCommandBuffer[] commandBuffers;
    private long[] imageAvailable;
    private long[] renderDone;
    private long[] inFlight;

    private static final int MAX_FRAMES_IN_FLIGHT = 2;
    private int frameIndex = 0;

    VkContext(Window window) {
        try (MemoryStack stack = MemoryStack.stackPush()) {

            PointerBuffer requiredExtensions = stack.mallocPointer(3);
            requiredExtensions.put(0, stack.UTF8(VK_KHR_SURFACE_EXTENSION_NAME));
            requiredExtensions.put(1, stack.UTF8(VK_EXT_METAL_SURFACE_EXTENSION_NAME));
            requiredExtensions.put(2, stack.UTF8(VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME));

            VkApplicationInfo app = VkApplicationInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_APPLICATION_INFO)
                    .pApplicationName(stack.UTF8("mesh"))
                    .apiVersion(VK_MAKE_API_VERSION(0, 1, 2, 0));

            VkInstanceCreateInfo instanceInfo = VkInstanceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO)
                    .pApplicationInfo(app)
                    .ppEnabledExtensionNames(requiredExtensions);

            PointerBuffer pInstance = stack.mallocPointer(1);
            check(vkCreateInstance(instanceInfo, null, pInstance), "vkCreateInstance");
            instance = new VkInstance(pInstance.get(0), instanceInfo);

            LongBuffer pSurface = stack.mallocLong(1);
            check(glfwCreateWindowSurface(instance, window.handle, null, pSurface), "glfwCreateWindowSurface");
            surface = pSurface.get(0);

            IntBuffer deviceCount = stack.mallocInt(1);
            check(vkEnumeratePhysicalDevices(instance, deviceCount, null), "count physical devices");
            if (deviceCount.get(0) == 0) {
                throw new IllegalStateException("no Vulkan-capable GPU found (is MoltenVK installed?)");
            }
            PointerBuffer physicalDevices = stack.mallocPointer(deviceCount.get(0));
            check(vkEnumeratePhysicalDevices(instance, deviceCount, physicalDevices), "enumerate physical devices");
            physicalDevice = new VkPhysicalDevice(physicalDevices.get(0), instance);

            IntBuffer queueFamilyCount = stack.mallocInt(1);
            vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice, queueFamilyCount, null);
            VkQueueFamilyProperties.Buffer families =
                    VkQueueFamilyProperties.calloc(queueFamilyCount.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice, queueFamilyCount, families);

            int foundQueueFamily = -1;
            IntBuffer presentSupport = stack.mallocInt(1);
            for (int i = 0; i < families.remaining() && foundQueueFamily < 0; i++) {
                vkGetPhysicalDeviceSurfaceSupportKHR(physicalDevice, i, surface, presentSupport);
                boolean graphics = (families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0;
                if (graphics && presentSupport.get(0) == VK_TRUE) {
                    foundQueueFamily = i;
                }
            }
            if (foundQueueFamily < 0) {
                throw new IllegalStateException("no queue family with graphics + present support");
            }
            this.queueFamily = foundQueueFamily;

            PointerBuffer deviceExtensions = stack.mallocPointer(2);
            deviceExtensions.put(0, stack.UTF8(VK_KHR_SWAPCHAIN_EXTENSION_NAME));
            deviceExtensions.put(1, stack.UTF8(VK_KHR_PORTABILITY_SUBSET_EXTENSION_NAME));

            float priority = 1.0f;
            VkDeviceQueueCreateInfo.Buffer queueInfo = VkDeviceQueueCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO)
                    .queueFamilyIndex(queueFamily)
                    .pQueuePriorities(stack.floats(priority));

            VkDeviceCreateInfo deviceInfo = VkDeviceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO)
                    .pQueueCreateInfos(queueInfo)
                    .ppEnabledExtensionNames(deviceExtensions);

            PointerBuffer pDevice = stack.mallocPointer(1);
            check(vkCreateDevice(physicalDevice, deviceInfo, null, pDevice), "vkCreateDevice");
            device = new VkDevice(pDevice.get(0), physicalDevice, deviceInfo);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, queueFamily, 0, pQueue);
            queue = new VkQueue(pQueue.get(0), device);
        }

        createSwapchainObjects();
        createFrameResources();
    }

    private void createSwapchainObjects() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(stack);
            check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice, surface, caps), "surface capabilities");

            IntBuffer formatCount = stack.mallocInt(1);
            vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, formatCount, null);
            VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.calloc(formatCount.get(0), stack);
            check(vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, formatCount, formats), "surface formats");

            swapchainFormat = formats.get(0).format();
            for (int i = 0; i < formats.remaining(); i++) {
                VkSurfaceFormatKHR f = formats.get(i);
                if (f.format() == VK_FORMAT_B8G8R8A8_UNORM
                        && f.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                    swapchainFormat = f.format();
                }
            }

            int imageCount = caps.minImageCount() + 1;
            if (caps.maxImageCount() > 0 && imageCount > caps.maxImageCount()) {
                imageCount = caps.maxImageCount();
            }
            swapchainWidth = caps.currentExtent().width();
            swapchainHeight = caps.currentExtent().height();

            VkSwapchainCreateInfoKHR swapInfo = VkSwapchainCreateInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR)
                    .surface(surface)
                    .minImageCount(imageCount)
                    .imageFormat(swapchainFormat)
                    .imageColorSpace(VK_COLOR_SPACE_SRGB_NONLINEAR_KHR)
                    .imageExtent(caps.currentExtent())
                    .imageArrayLayers(1)
                    .imageUsage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
                    .imageSharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .preTransform(caps.currentTransform())
                    .compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)
                    .presentMode(VK_PRESENT_MODE_FIFO_KHR)
                    .clipped(true);

            LongBuffer pSwapchain = stack.mallocLong(1);
            check(vkCreateSwapchainKHR(device, swapInfo, null, pSwapchain), "vkCreateSwapchainKHR");
            swapchain = pSwapchain.get(0);

            IntBuffer imagesCount = stack.mallocInt(1);
            check(vkGetSwapchainImagesKHR(device, swapchain, imagesCount, null), "count swapchain images");
            LongBuffer images = stack.mallocLong(imagesCount.get(0));
            check(vkGetSwapchainImagesKHR(device, swapchain, imagesCount, images), "get swapchain images");

            swapchainImages = new long[imagesCount.get(0)];
            swapchainViews = new long[imagesCount.get(0)];
            for (int i = 0; i < imagesCount.get(0); i++) {
                swapchainImages[i] = images.get(i);

                VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                        .image(images.get(i))
                        .viewType(VK_IMAGE_VIEW_TYPE_2D)
                        .format(swapchainFormat)
                        .subresourceRange(as -> as
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .levelCount(1)
                                .layerCount(1));
                LongBuffer pView = stack.mallocLong(1);
                check(vkCreateImageView(device, viewInfo, null, pView), "vkCreateImageView");
                swapchainViews[i] = pView.get(0);
            }
        }
    }

    private void destroySwapchainObjects() {
        if (swapchainViews != null) {
            for (long view : swapchainViews) {
                vkDestroyImageView(device, view, null);
            }
        }
        if (swapchain != NULL) {
            vkDestroySwapchainKHR(device, swapchain, null);
            swapchain = NULL;
        }
    }

    private void createFrameResources() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO)
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(queueFamily);
            LongBuffer pPool = stack.mallocLong(1);
            check(vkCreateCommandPool(device, poolInfo, null, pPool), "vkCreateCommandPool");
            commandPool = pPool.get(0);

            VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .commandPool(commandPool)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(MAX_FRAMES_IN_FLIGHT);
            PointerBuffer pCommandBuffers = stack.mallocPointer(MAX_FRAMES_IN_FLIGHT);
            check(vkAllocateCommandBuffers(device, allocInfo, pCommandBuffers), "allocate command buffers");
            commandBuffers = new VkCommandBuffer[MAX_FRAMES_IN_FLIGHT];
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                commandBuffers[i] = new VkCommandBuffer(pCommandBuffers.get(i), device);
            }

            imageAvailable = new long[MAX_FRAMES_IN_FLIGHT];
            renderDone = new long[MAX_FRAMES_IN_FLIGHT];
            inFlight = new long[MAX_FRAMES_IN_FLIGHT];
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                imageAvailable[i] = createSemaphore();
                renderDone[i] = createSemaphore();
                inFlight[i] = createFence(true);
            }
        }
    }

    private long createSemaphore() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreCreateInfo info = VkSemaphoreCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateSemaphore(device, info, null, p), "vkCreateSemaphore");
            return p.get(0);
        }
    }

    private long createFence(boolean signaled) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFenceCreateInfo info = VkFenceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO)
                    .flags(signaled ? VK_FENCE_CREATE_SIGNALED_BIT : 0);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateFence(device, info, null, p), "vkCreateFence");
            return p.get(0);
        }
    }

    void renderFrame(Window window) {
        vkWaitForFences(device, inFlight[frameIndex], true, -1L);
        vkResetFences(device, inFlight[frameIndex]);
        int imageIndex = acquireImage();
        VkCommandBuffer cmd = commandBuffers[frameIndex];

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            check(vkBeginCommandBuffer(cmd, beginInfo), "vkBeginCommandBuffer");

            VkClearColorValue clearColor = VkClearColorValue.calloc(stack);
            clearColor.float32().put(DUSK_CLEAR).rewind();
            VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack)
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .levelCount(1)
                    .layerCount(1);

            imageBarrier(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            vkCmdClearColorImage(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, clearColor, range);
            imageBarrier(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                    VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0);

            check(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");

            VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pWaitSemaphores(stack.longs(imageAvailable[frameIndex]))
                    .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT))
                    .pCommandBuffers(cmdPtr(stack, cmd))
                    .pSignalSemaphores(stack.longs(renderDone[frameIndex]));
            check(vkQueueSubmit(queue, submitInfo, inFlight[frameIndex]), "vkQueueSubmit");
        }

        present(imageIndex);
        frameIndex = (frameIndex + 1) % MAX_FRAMES_IN_FLIGHT;
    }

    private int acquireImage() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer pImageIndex = stack.mallocInt(1);
            int result = vkAcquireNextImageKHR(device, swapchain, 1_000_000_000L,
                    imageAvailable[frameIndex], NULL, pImageIndex);
            if (result == VK_ERROR_OUT_OF_DATE_KHR) {
                recreateSwapchain();
                return acquireImage();
            }
            check(result, "vkAcquireNextImageKHR");
            return pImageIndex.get(0);
        }
    }

    private void present(int imageIndex) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPresentInfoKHR presentInfo = VkPresentInfoKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PRESENT_INFO_KHR)
                    .pWaitSemaphores(stack.longs(renderDone[frameIndex]))
                    .pSwapchains(stack.longs(swapchain))
                    .pImageIndices(stack.ints(imageIndex));
            int result = vkQueuePresentKHR(queue, presentInfo);
            if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) {
                recreateSwapchain();
            } else {
                check(result, "vkQueuePresentKHR");
            }
        }
    }

    private void imageBarrier(VkCommandBuffer cmd, long image,
                              int oldLayout, int newLayout, int srcAccess, int dstAccess) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageMemoryBarrier barrier = VkImageMemoryBarrier.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(oldLayout)
                    .newLayout(newLayout)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .subresourceRange(sr -> sr
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .levelCount(1)
                            .layerCount(1))
                    .srcAccessMask(srcAccess)
                    .dstAccessMask(dstAccess);
            VkImageMemoryBarrier.Buffer barrierBuf = VkImageMemoryBarrier.calloc(1, stack);
            barrierBuf.put(0, barrier);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                    0, null, null, barrierBuf);
        }
    }

    private void recreateSwapchain() {
        vkDeviceWaitIdle(device);
        destroySwapchainObjects();
        createSwapchainObjects();
    }

    void waitIdle() {
        vkDeviceWaitIdle(device);
    }

    byte[] readBackFrame(Window window) {
        int imageIndex = acquireImage();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);

            long rowPitch = swapchainWidth * 4L;
            long rowAligned = (rowPitch + 255) / 256 * 256;
            long bufferSize = rowAligned * swapchainHeight;

            VkBufferCreateInfo bufInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(bufferSize)
                    .usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer pBuffer = stack.mallocLong(1);
            check(vkCreateBuffer(device, bufInfo, null, pBuffer), "readback vkCreateBuffer");
            long buffer = pBuffer.get(0);

            VkMemoryRequirements memReq = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, memReq);
            int memoryType = findMemoryType(memProps, memReq.memoryTypeBits(),
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReq.size())
                    .memoryTypeIndex(memoryType);
            LongBuffer pMemory = stack.mallocLong(1);
            check(vkAllocateMemory(device, allocInfo, null, pMemory), "readback vkAllocateMemory");
            long memory = pMemory.get(0);
            check(vkBindBufferMemory(device, buffer, memory, 0), "readback vkBindBufferMemory");

            VkCommandBuffer cmd = commandBuffers[frameIndex];
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            check(vkBeginCommandBuffer(cmd, beginInfo), "readback begin");

            imageBarrier(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    0, VK_ACCESS_TRANSFER_READ_BIT);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0)
                    .bufferRowLength(swapchainWidth)
                    .bufferImageHeight(swapchainHeight)
                    .imageSubresource(sub -> sub
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .layerCount(1))
                    .imageExtent(it -> it
                            .width(swapchainWidth)
                            .height(swapchainHeight)
                            .depth(1));
            vkCmdCopyImageToBuffer(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, region);

            check(vkEndCommandBuffer(cmd), "readback end");
            check(vkQueueSubmit(queue, VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(cmdPtr(stack, cmd)), NULL), "readback submit");
            check(vkQueueWaitIdle(queue), "readback queue wait");

            PointerBuffer pData = stack.mallocPointer(1);
            check(vkMapMemory(device, memory, 0, bufferSize, 0, pData), "readback vkMapMemory");
            ByteBuffer mapped = org.lwjgl.system.MemoryUtil.memByteBuffer(pData.get(0), (int) bufferSize);

            byte[] out = new byte[swapchainWidth * swapchainHeight * 4];
            for (int y = 0; y < swapchainHeight; y++) {
                mapped.position((int) (y * rowAligned));
                mapped.get(out, y * swapchainWidth * 4, swapchainWidth * 4);
            }

            vkUnmapMemory(device, memory);
            vkFreeMemory(device, memory, null);
            vkDestroyBuffer(device, buffer, null);
            return out;
        }
    }

    private static PointerBuffer cmdPtr(MemoryStack stack, VkCommandBuffer cmd) {
        PointerBuffer p = stack.mallocPointer(1);
        p.put(0, cmd.address());
        return p;
    }

    private static int findMemoryType(VkPhysicalDeviceMemoryProperties props, int typeBits, int required) {
        for (int i = 0; i < props.memoryTypeCount(); i++) {
            if ((typeBits & (1 << i)) != 0
                    && (props.memoryTypes(i).propertyFlags() & required) == required) {
                return i;
            }
        }
        throw new IllegalStateException("no suitable memory type");
    }

    int[] swapchainSize() {
        return new int[]{swapchainWidth, swapchainHeight};
    }

    @Override
    public void close() {
        vkDeviceWaitIdle(device);
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(device, imageAvailable[i], null);
            vkDestroySemaphore(device, renderDone[i], null);
            vkDestroyFence(device, inFlight[i], null);
        }
        vkDestroyCommandPool(device, commandPool, null);
        destroySwapchainObjects();
        vkDestroySurfaceKHR(instance, surface, null);
        vkDestroyDevice(device, null);
        vkDestroyInstance(instance, null);
    }

    private static void check(int result, String what) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(what + " failed: " + -result);
        }
    }
}
