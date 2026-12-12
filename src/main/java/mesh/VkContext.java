package mesh;

import org.lwjgl.PointerBuffer;
import org.lwjgl.BufferUtils;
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

    private static final int INSTANCE_FLOATS = 9;
    private static final int INSTANCE_BYTES = INSTANCE_FLOATS * 4;
    private static final int PUSH_CONST_BYTES = 24;

    private final VkInstance instance;
    private final VkPhysicalDevice physicalDevice;
    private final VkDevice device;
    private final int queueFamily;
    private final VkQueue queue;
    private final FontAtlas atlas;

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

    private long renderPass = NULL;
    private long[] framebuffers;

    private long fontImage = NULL;
    private long fontMemory = NULL;
    private long fontView = NULL;
    private long fontSampler = NULL;

    private long descriptorSetLayout = NULL;
    private long descriptorPool = NULL;
    private long descriptorSet;

    private long pipelineLayout = NULL;
    private long pipeline = NULL;

    private long quadBuffer = NULL;
    private long quadMemory = NULL;

    private long[] instanceBuffers = new long[MAX_FRAMES_IN_FLIGHT];
    private long[] instanceMemories = new long[MAX_FRAMES_IN_FLIGHT];
    private ByteBuffer[] instanceMapped = new ByteBuffer[MAX_FRAMES_IN_FLIGHT];
    private int instanceCols = -1;
    private int instanceRows = -1;

    VkContext(Window window, FontAtlas atlas) {
        this.atlas = atlas;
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
        createRenderPass();
        createFontImage();
        createDescriptorSet();
        createPipeline();
        createFramebuffers();
        createQuadBuffer();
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
        destroyFramebuffers();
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

    private void createFramebuffers() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            framebuffers = new long[swapchainViews.length];
            for (int i = 0; i < swapchainViews.length; i++) {
                VkFramebufferCreateInfo info = VkFramebufferCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                        .renderPass(renderPass)
                        .pAttachments(stack.longs(swapchainViews[i]))
                        .width(swapchainWidth)
                        .height(swapchainHeight)
                        .layers(1);
                LongBuffer pFb = stack.mallocLong(1);
                check(vkCreateFramebuffer(device, info, null, pFb), "vkCreateFramebuffer");
                framebuffers[i] = pFb.get(0);
            }
        }
    }

    private void destroyFramebuffers() {
        if (framebuffers != null) {
            for (long fb : framebuffers) {
                vkDestroyFramebuffer(device, fb, null);
            }
            framebuffers = null;
        }
    }

    private void createRenderPass() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer color = VkAttachmentDescription.calloc(1, stack)
                    .format(swapchainFormat)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependency = VkSubpassDependency.calloc(1, stack)
                    .srcSubpass(VK_SUBPASS_EXTERNAL)
                    .dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(0)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);

            VkRenderPassCreateInfo info = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(color)
                    .pSubpasses(subpass)
                    .pDependencies(dependency);

            LongBuffer pPass = stack.mallocLong(1);
            check(vkCreateRenderPass(device, info, null, pPass), "vkCreateRenderPass");
            renderPass = pPass.get(0);
        }
    }

    private void createFontImage() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int w = FontAtlas.ATLAS_W;
            int h = FontAtlas.ATLAS_H;
            long imageSize = w * (long) h;

            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R8_UNORM)
                    .extent(it -> it.width(w).height(h).depth(1))
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            LongBuffer pImage = stack.mallocLong(1);
            check(vkCreateImage(device, imageInfo, null, pImage), "font vkCreateImage");
            fontImage = pImage.get(0);

            VkMemoryRequirements memReq = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, fontImage, memReq);
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
            int memoryType = findMemoryType(memProps, memReq.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReq.size())
                    .memoryTypeIndex(memoryType);
            LongBuffer pMemory = stack.mallocLong(1);
            check(vkAllocateMemory(device, allocInfo, null, pMemory), "font vkAllocateMemory");
            fontMemory = pMemory.get(0);
            check(vkBindImageMemory(device, fontImage, fontMemory, 0), "font vkBindImageMemory");

            ByteBuffer staging = BufferUtils.createByteBuffer((int) imageSize);
            staging.put(atlas.alpha).flip();

            long stagingBuffer = createBuffer(imageSize, VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, stack);
            long stagingMemory = lastBufferMemory;
            long mappedPtr = mapBuffer(stagingBuffer, imageSize, stack);
            ByteBuffer target = org.lwjgl.system.MemoryUtil.memByteBuffer(mappedPtr, (int) imageSize);
            target.put(staging).rewind();
            vkUnmapMemory(device, stagingBuffer);
            staging.clear();

            VkCommandBuffer cmd = beginOneTimeCommands(stack);

            imageBarrier(cmd, fontImage,
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    0, VK_ACCESS_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0)
                    .bufferRowLength(0)
                    .bufferImageHeight(0)
                    .imageSubresource(sub -> sub
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .layerCount(1))
                    .imageExtent(it -> it
                            .width(w)
                            .height(h)
                            .depth(1));
            vkCmdCopyBufferToImage(cmd, stagingBuffer, fontImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            imageBarrier(cmd, fontImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT);

            endOneTimeCommands(cmd, stack);

            vkDestroyBuffer(device, stagingBuffer, null);
            vkFreeMemory(device, stagingMemory, null);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(fontImage)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R8_UNORM)
                    .subresourceRange(as -> as
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .levelCount(1)
                            .layerCount(1));
            LongBuffer pView = stack.mallocLong(1);
            check(vkCreateImageView(device, viewInfo, null, pView), "font vkCreateImageView");
            fontView = pView.get(0);

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(VK_FILTER_LINEAR)
                    .minFilter(VK_FILTER_LINEAR)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            LongBuffer pSampler = stack.mallocLong(1);
            check(vkCreateSampler(device, samplerInfo, null, pSampler), "vkCreateSampler");
            fontSampler = pSampler.get(0);
        }
    }

    private void createDescriptorSet() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer binding = VkDescriptorSetLayoutBinding.calloc(1, stack)
                    .binding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .pImmutableSamplers(null);

            VkDescriptorSetLayoutCreateInfo layoutInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                    .pBindings(binding);
            LongBuffer pLayout = stack.mallocLong(1);
            check(vkCreateDescriptorSetLayout(device, layoutInfo, null, pLayout), "vkCreateDescriptorSetLayout");
            descriptorSetLayout = pLayout.get(0);

            VkDescriptorPoolSize.Buffer poolSize = VkDescriptorPoolSize.calloc(1, stack)
                    .type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1);
            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .maxSets(1)
                    .pPoolSizes(poolSize);
            LongBuffer pPool = stack.mallocLong(1);
            check(vkCreateDescriptorPool(device, poolInfo, null, pPool), "vkCreateDescriptorPool");
            descriptorPool = pPool.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(descriptorPool)
                    .pSetLayouts(stack.longs(descriptorSetLayout));
            LongBuffer pSet = stack.mallocLong(1);
            check(vkAllocateDescriptorSets(device, allocInfo, pSet), "vkAllocateDescriptorSets");
            descriptorSet = pSet.get(0);

            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack);
            imageInfo.get(0)
                    .sampler(fontSampler)
                    .imageView(fontView)
                    .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(descriptorSet)
                    .dstBinding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1)
                    .pImageInfo(imageInfo);
            vkUpdateDescriptorSets(device, write, null);
        }
    }

    private void createPipeline() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer vertCode = loadSpirv("/spirv/glyph.vert.spv");
            ByteBuffer fragCode = loadSpirv("/spirv/glyph.frag.spv");

            long vertModule = createShaderModule(vertCode, stack);
            long fragModule = createShaderModule(fragCode, stack);

            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(vertModule)
                    .pName(stack.UTF8("main"));
            stages.get(1)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(fragModule)
                    .pName(stack.UTF8("main"));

            VkVertexInputBindingDescription.Buffer bindings = VkVertexInputBindingDescription.calloc(2, stack);
            bindings.get(0)
                    .binding(0)
                    .stride(2 * 4)
                    .inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
            bindings.get(1)
                    .binding(1)
                    .stride(INSTANCE_BYTES)
                    .inputRate(VK_VERTEX_INPUT_RATE_INSTANCE);

            VkVertexInputAttributeDescription.Buffer attrs = VkVertexInputAttributeDescription.calloc(6, stack);
            attrs.get(0).location(0).binding(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
            attrs.get(1).location(1).binding(1).format(VK_FORMAT_R32_SFLOAT).offset(0);
            attrs.get(2).location(2).binding(1).format(VK_FORMAT_R32_SFLOAT).offset(4);
            attrs.get(3).location(3).binding(1).format(VK_FORMAT_R32_SFLOAT).offset(8);
            attrs.get(4).location(4).binding(1).format(VK_FORMAT_R32G32B32_SFLOAT).offset(12);
            attrs.get(5).location(5).binding(1).format(VK_FORMAT_R32G32B32_SFLOAT).offset(24);

            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO)
                    .pVertexBindingDescriptions(bindings)
                    .pVertexAttributeDescriptions(attrs);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO)
                    .viewportCount(1)
                    .scissorCount(1);

            VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO)
                    .polygonMode(VK_POLYGON_MODE_FILL)
                    .cullMode(VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE)
                    .lineWidth(1.0f);

            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO)
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

            VkPipelineColorBlendAttachmentState.Buffer blend = VkPipelineColorBlendAttachmentState.calloc(1, stack)
                    .blendEnable(false)
                    .colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                            | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT);

            VkPipelineColorBlendStateCreateInfo colorBlend = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO)
                    .pAttachments(blend);

            IntBuffer dynamicStates = stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR);
            VkPipelineDynamicStateCreateInfo dynamicState = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
                    .pDynamicStates(dynamicStates);

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_VERTEX_BIT)
                    .offset(0)
                    .size(PUSH_CONST_BYTES);

            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(descriptorSetLayout))
                    .pPushConstantRanges(pushRange);
            LongBuffer pLayout = stack.mallocLong(1);
            check(vkCreatePipelineLayout(device, layoutInfo, null, pLayout), "vkCreatePipelineLayout");
            pipelineLayout = pLayout.get(0);

            VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack)
                    .sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO)
                    .pStages(stages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pRasterizationState(raster)
                    .pMultisampleState(multisample)
                    .pColorBlendState(colorBlend)
                    .pDynamicState(dynamicState)
                    .layout(pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(0);

            LongBuffer pPipeline = stack.mallocLong(1);
            check(vkCreateGraphicsPipelines(device, NULL, pipelineInfo, null, pPipeline), "vkCreateGraphicsPipelines");
            pipeline = pPipeline.get(0);

            vkDestroyShaderModule(device, fragModule, null);
            vkDestroyShaderModule(device, vertModule, null);
        }
    }

    private long createShaderModule(ByteBuffer code, MemoryStack stack) {
        VkShaderModuleCreateInfo info = VkShaderModuleCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO)
                .pCode(code);
        LongBuffer pModule = stack.mallocLong(1);
        check(vkCreateShaderModule(device, info, null, pModule), "vkCreateShaderModule");
        return pModule.get(0);
    }

    private static ByteBuffer loadSpirv(String resource) {
        try (java.io.InputStream in = VkContext.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing shader resource " + resource);
            }
            byte[] bytes = in.readAllBytes();
            ByteBuffer direct = BufferUtils.createByteBuffer(bytes.length);
            direct.put(bytes).flip();
            return direct;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("failed to read " + resource, e);
        }
    }

    private void createQuadBuffer() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer corners = BufferUtils.createByteBuffer(6 * 2 * 4);
            corners.putFloat(0).putFloat(0)
                    .putFloat(1).putFloat(0)
                    .putFloat(1).putFloat(1)
                    .putFloat(0).putFloat(0)
                    .putFloat(1).putFloat(1)
                    .putFloat(0).putFloat(1)
                    .flip();

            long size = corners.remaining();
            quadBuffer = createBuffer(size, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, stack);
            quadMemory = lastBufferMemory;
            long mappedPtr = mapBuffer(quadBuffer, size, stack);
            org.lwjgl.system.MemoryUtil.memByteBuffer(mappedPtr, (int) size).put(corners);
            vkUnmapMemory(device, quadBuffer);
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
                    0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                    VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT);
            vkCmdClearColorImage(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, clearColor, range);
            imageBarrier(cmd, swapchainImages[imageIndex],
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                    VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);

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

    void renderFrame(Window window, TerminalGrid grid) {
        vkWaitForFences(device, inFlight[frameIndex], true, -1L);
        vkResetFences(device, inFlight[frameIndex]);
        int imageIndex = acquireImage();
        VkCommandBuffer cmd = commandBuffers[frameIndex];

        ensureInstanceBuffers(grid.cols, grid.rows);

        int[] fb = window.framebufferSize();
        float cellW = fb[0] / (float) grid.cols;
        float cellH = fb[1] / (float) grid.rows;

        ByteBuffer inst = instanceMapped[frameIndex];
        inst.clear();
        int instanceCount = 0;
        int total = grid.cols * grid.rows;
        for (int i = 0; i < total; i++) {
            int g = grid.glyphAt(i);
            int bg = grid.bgAt(i);
            if (g == 0 && bg == -1) {
                continue;
            }
            int fgIdx = grid.fgAt(i);
            float fr, fgc, fbl;
            if (g != 0) {
                int[] rgb = Palette.rgb(fgIdx);
                fr = rgb[0] / 255f;
                fgc = rgb[1] / 255f;
                fbl = rgb[2] / 255f;
            } else {
                fr = 0f;
                fgc = 0f;
                fbl = 0f;
            }
            float br, bgc, bbl;
            if (bg != -1) {
                int[] rgb = Palette.rgb(bg);
                br = rgb[0] / 255f;
                bgc = rgb[1] / 255f;
                bbl = rgb[2] / 255f;
            } else {
                br = DUSK_CLEAR[0];
                bgc = DUSK_CLEAR[1];
                bbl = DUSK_CLEAR[2];
            }
            inst.putFloat(i % grid.cols);
            inst.putFloat(i / grid.cols);
            inst.putFloat(g);
            inst.putFloat(fr).putFloat(fgc).putFloat(fbl);
            inst.putFloat(br).putFloat(bgc).putFloat(bbl);
            instanceCount++;
        }
        inst.flip();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            check(vkBeginCommandBuffer(cmd, beginInfo), "vkBeginCommandBuffer");

            VkClearValue.Buffer clear = VkClearValue.calloc(1, stack);
            clear.get(0).color().float32().put(DUSK_CLEAR).rewind();

            VkRenderPassBeginInfo rpInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(renderPass)
                    .framebuffer(framebuffers[imageIndex])
                    .renderArea(ra -> ra
                            .offset(o -> o.set(0, 0))
                            .extent(e -> e.width(swapchainWidth).height(swapchainHeight)))
                    .pClearValues(clear);
            vkCmdBeginRenderPass(cmd, rpInfo, VK_SUBPASS_CONTENTS_INLINE);

            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);

            VkViewport.Buffer viewport = VkViewport.calloc(1, stack);
            viewport.get(0).set(0, 0, fb[0], fb[1], 0, 1);
            vkCmdSetViewport(cmd, 0, viewport);

            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.get(0).offset(o -> o.set(0, 0));
            scissor.get(0).extent(e -> e.width(fb[0]).height(fb[1]));
            vkCmdSetScissor(cmd, 0, scissor);

            LongBuffer vertexBuffers = stack.longs(quadBuffer, instanceBuffers[frameIndex]);
            LongBuffer offsets = stack.longs(0L, 0L);
            vkCmdBindVertexBuffers(cmd, 0, vertexBuffers, offsets);

            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout,
                    0, stack.longs(descriptorSet), null);

            ByteBuffer push = stack.malloc(PUSH_CONST_BYTES);
            push.putFloat(fb[0]).putFloat(fb[1])
                    .putFloat(cellW).putFloat(cellH)
                    .putFloat(FontAtlas.GRID).putFloat(FontAtlas.GRID)
                    .flip();
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_VERTEX_BIT, 0, push);

            vkCmdDraw(cmd, 6, instanceCount, 0, 0);

            vkCmdEndRenderPass(cmd);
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

    private void ensureInstanceBuffers(int cols, int rows) {
        if (cols == instanceCols && rows == instanceRows) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            destroyInstanceBuffers();
            long size = (long) cols * rows * INSTANCE_BYTES;
            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                instanceBuffers[i] = createBuffer(size, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
                        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, stack);
                instanceMemories[i] = lastBufferMemory;
                long ptr = mapBuffer(instanceBuffers[i], size, stack);
                instanceMapped[i] = org.lwjgl.system.MemoryUtil.memByteBuffer(ptr, (int) size);
            }
            instanceCols = cols;
            instanceRows = rows;
        }
    }

    private void destroyInstanceBuffers() {
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            if (instanceBuffers[i] != NULL) {
                instanceMapped[i] = null;
                vkDestroyBuffer(device, instanceBuffers[i], null);
                instanceBuffers[i] = NULL;
            }
            if (instanceMemories[i] != NULL) {
                vkFreeMemory(device, instanceMemories[i], null);
                instanceMemories[i] = NULL;
            }
        }
        instanceCols = -1;
        instanceRows = -1;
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
                              int oldLayout, int newLayout, int srcAccess, int dstAccess,
                              int srcStage, int dstStage) {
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
            vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrierBuf);
        }
    }

    private VkCommandBuffer beginOneTimeCommands(MemoryStack stack) {
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                .commandPool(commandPool)
                .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                .commandBufferCount(1);
        PointerBuffer pCmd = stack.mallocPointer(1);
        check(vkAllocateCommandBuffers(device, allocInfo, pCmd), "one-time allocate");
        VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
                .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
        check(vkBeginCommandBuffer(cmd, beginInfo), "one-time begin");
        return cmd;
    }

    private void endOneTimeCommands(VkCommandBuffer cmd, MemoryStack stack) {
        check(vkEndCommandBuffer(cmd), "one-time end");
        VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                .pCommandBuffers(cmdPtr(stack, cmd));
        check(vkQueueSubmit(queue, submitInfo, NULL), "one-time submit");
        check(vkQueueWaitIdle(queue), "one-time wait");
        vkFreeCommandBuffers(device, commandPool, cmdPtr(stack, cmd));
    }

    private long lastBufferMemory;

    private long createBuffer(long size, int usage, int memoryProperties, MemoryStack stack) {
        VkBufferCreateInfo bufInfo = VkBufferCreateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                .size(size)
                .usage(usage)
                .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
        LongBuffer pBuffer = stack.mallocLong(1);
        check(vkCreateBuffer(device, bufInfo, null, pBuffer), "vkCreateBuffer");
        long buffer = pBuffer.get(0);

        VkMemoryRequirements memReq = VkMemoryRequirements.calloc(stack);
        vkGetBufferMemoryRequirements(device, buffer, memReq);
        VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
        vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
        int memoryType = findMemoryType(memProps, memReq.memoryTypeBits(), memoryProperties);

        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                .allocationSize(memReq.size())
                .memoryTypeIndex(memoryType);
        LongBuffer pMemory = stack.mallocLong(1);
        check(vkAllocateMemory(device, allocInfo, null, pMemory), "vkAllocateMemory");
        long memory = pMemory.get(0);
        check(vkBindBufferMemory(device, buffer, memory, 0), "vkBindBufferMemory");

        lastBufferMemory = memory;
        return buffer;
    }

    private long mapBuffer(long buffer, long size, MemoryStack stack) {
        PointerBuffer pData = stack.mallocPointer(1);
        check(vkMapMemory(device, lastBufferMemory, 0, size, 0, pData), "vkMapMemory");
        return pData.get(0);
    }

    private void recreateSwapchain() {
        vkDeviceWaitIdle(device);
        destroySwapchainObjects();
        createSwapchainObjects();
        createFramebuffers();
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
                    0, VK_ACCESS_TRANSFER_READ_BIT,
                    VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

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
        destroyInstanceBuffers();
        if (quadBuffer != NULL) {
            vkDestroyBuffer(device, quadBuffer, null);
        }
        if (quadMemory != NULL) {
            vkFreeMemory(device, quadMemory, null);
        }
        if (pipeline != NULL) {
            vkDestroyPipeline(device, pipeline, null);
        }
        if (pipelineLayout != NULL) {
            vkDestroyPipelineLayout(device, pipelineLayout, null);
        }
        if (descriptorPool != NULL) {
            vkDestroyDescriptorPool(device, descriptorPool, null);
        }
        if (descriptorSetLayout != NULL) {
            vkDestroyDescriptorSetLayout(device, descriptorSetLayout, null);
        }
        if (fontSampler != NULL) {
            vkDestroySampler(device, fontSampler, null);
        }
        if (fontView != NULL) {
            vkDestroyImageView(device, fontView, null);
        }
        if (fontImage != NULL) {
            vkDestroyImage(device, fontImage, null);
        }
        if (fontMemory != NULL) {
            vkFreeMemory(device, fontMemory, null);
        }
        if (renderPass != NULL) {
            vkDestroyRenderPass(device, renderPass, null);
        }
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
