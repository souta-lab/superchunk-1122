package dev.superchunk.gpu;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

/**
 * One compiled GLSL compute shader plus its storage buffers, on top of
 * {@link VkComputeBackend} (q-superchunk-port-0215).
 *
 * <p>Shape: GLSL is compiled to SPIR-V at runtime with shaderc (design
 * §6; a SPIR-V disk cache is a follow-up, not part of this first
 * landing). Buffers are host-visible /
 * host-coherent storage buffers created in binding order; {@link #dispatch}
 * records a fresh one-time command buffer, submits it on the compute
 * queue and waits on a fence, so on return every buffer write is visible
 * to the host.
 */
public final class VkComputeProgram implements AutoCloseable {

    /**
     * Destroys one buffer created by {@link #createBuffer} and frees its
     * memory. The caller must keep creation order in mind: {@link #dispatch}
     * binds live buffers in creation order, so per-call buffers must all be
     * destroyed before the next dispatch on the same program.
     */
    public void destroyBuffer(Buffer b) {
        if (closed) {
            return;
        }
        if (buffers.remove(b)) {
            if (b.mappedAddress != NULL) {
                vkUnmapMemory(device, b.memory);
            }
            vkDestroyBuffer(device, b.buffer, null);
            vkFreeMemory(device, b.memory, null);
        }
    }

    /** A host-visible persistently-mapped storage buffer owned by a program. */
    public static final class Buffer {
        private final long buffer;
        private final long memory;
        private final long size;
        private final long mappedAddress;

        private Buffer(long buffer, long memory, long size, long mappedAddress) {
            this.buffer = buffer;
            this.memory = memory;
            this.size = size;
            this.mappedAddress = mappedAddress;
        }

        public long size() {
            return size;
        }

        public long mappedAddress() {
            return mappedAddress;
        }

        /** Returns a fresh native-order ByteBuffer view over the mapped range [0, bytes). */
        public ByteBuffer mappedByteBuffer(int bytes) {
            return MemoryUtil.memByteBuffer(mappedAddress, bytes).order(ByteOrder.nativeOrder());
        }
    }

    private final VkDevice device;
    private final long shaderModule;
    private final long descriptorSetLayout;
    private final long pipelineLayout;
    private final long pipeline;
    private final long descriptorPool;
    private final long descriptorSet;
    private final long commandPool;
    private final VkCommandBuffer reusableCmd;
    private final long reusableFence;
    private final List<Buffer> buffers = new ArrayList<>();
    private boolean closed;

    private VkComputeProgram(VkDevice device, long shaderModule, long descriptorSetLayout,
                             long pipelineLayout, long pipeline, long descriptorPool,
                             long descriptorSet, long commandPool,
                             VkCommandBuffer reusableCmd, long reusableFence) {
        this.device = device;
        this.shaderModule = shaderModule;
        this.descriptorSetLayout = descriptorSetLayout;
        this.pipelineLayout = pipelineLayout;
        this.pipeline = pipeline;
        this.descriptorPool = descriptorPool;
        this.descriptorSet = descriptorSet;
        this.commandPool = commandPool;
        this.reusableCmd = reusableCmd;
        this.reusableFence = reusableFence;
    }

    /** Compiles GLSL compute source (entry point "main") into a pipeline. */
    public static VkComputeProgram compile(String glslSource, int storageBufferCount) {
        if (!VkComputeBackend.isAvailable()) {
            throw new IllegalStateException("Vulkan compute backend is not available");
        }
        ByteBuffer spirv = compileGlslToSpirv(glslSource);
        VkDevice device = VkComputeBackend.getDevice();
        try (MemoryStack stack = stackPush()) {
            VkShaderModuleCreateInfo moduleInfo = VkShaderModuleCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO)
                    .pCode(spirv);
            LongBuffer pModule = stack.mallocLong(1);
            checkVk(vkCreateShaderModule(device, moduleInfo, null, pModule), "vkCreateShaderModule");
            long module = pModule.get(0);

            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(storageBufferCount, stack);
            for (int i = 0; i < storageBufferCount; i++) {
                bindings.get(i)
                        .binding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            VkDescriptorSetLayoutCreateInfo layoutInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO)
                    .pBindings(bindings);
            LongBuffer pLayout = stack.mallocLong(1);
            checkVk(vkCreateDescriptorSetLayout(device, layoutInfo, null, pLayout),
                    "vkCreateDescriptorSetLayout");
            long setLayout = pLayout.get(0);

            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO)
                    .pSetLayouts(stack.longs(setLayout));
            LongBuffer pPipelineLayout = stack.mallocLong(1);
            checkVk(vkCreatePipelineLayout(device, pipelineLayoutInfo, null, pPipelineLayout),
                    "vkCreatePipelineLayout");
            long pipelineLayout = pPipelineLayout.get(0);

            VkPipelineShaderStageCreateInfo stageInfo = VkPipelineShaderStageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO)
                    .stage(VK_SHADER_STAGE_COMPUTE_BIT)
                    .module(module)
                    .pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer pipelineInfo = VkComputePipelineCreateInfo.calloc(1, stack);
            pipelineInfo.get(0)
                    .sType(VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO)
                    .stage(stageInfo)
                    .layout(pipelineLayout);
            LongBuffer pPipeline = stack.mallocLong(1);
            checkVk(vkCreateComputePipelines(device, NULL, pipelineInfo, null, pPipeline),
                    "vkCreateComputePipelines");
            long pipeline = pPipeline.get(0);

            VkDescriptorPoolSize.Buffer poolSize = VkDescriptorPoolSize.calloc(1, stack);
            poolSize.get(0)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(storageBufferCount);
            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .pPoolSizes(poolSize)
                    .maxSets(1);
            LongBuffer pPool = stack.mallocLong(1);
            checkVk(vkCreateDescriptorPool(device, poolInfo, null, pPool), "vkCreateDescriptorPool");
            long pool = pPool.get(0);

            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                    .descriptorPool(pool)
                    .pSetLayouts(stack.longs(setLayout));
            LongBuffer pSet = stack.mallocLong(1);
            checkVk(vkAllocateDescriptorSets(device, allocInfo, pSet), "vkAllocateDescriptorSets");
            long set = pSet.get(0);

            VkCommandPoolCreateInfo cmdPoolInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO)
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(VkComputeBackend.getQueueFamilyIndex());
            LongBuffer pCmdPool = stack.mallocLong(1);
            checkVk(vkCreateCommandPool(device, cmdPoolInfo, null, pCmdPool), "vkCreateCommandPool");
            long cmdPool = pCmdPool.get(0);

            VkCommandBufferAllocateInfo cmdAlloc = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .commandPool(cmdPool)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(1);
            PointerBuffer pCmd = stack.mallocPointer(1);
            checkVk(vkAllocateCommandBuffers(device, cmdAlloc, pCmd), "vkAllocateCommandBuffers");
            VkCommandBuffer reusableCmd = new VkCommandBuffer(pCmd.get(0), device);

            LongBuffer pFence = stack.mallocLong(1);
            checkVk(vkCreateFence(device, VkFenceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO), null, pFence), "vkCreateFence");
            long reusableFence = pFence.get(0);

            return new VkComputeProgram(device, module, setLayout, pipelineLayout, pipeline,
                    pool, set, cmdPool, reusableCmd, reusableFence);
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    private static ByteBuffer compileGlslToSpirv(String glslSource) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        if (compiler == NULL) {
            throw new IllegalStateException("shaderc_compiler_initialize failed");
        }
        long options = Shaderc.shaderc_compile_options_initialize();
        try {
            Shaderc.shaderc_compile_options_set_source_language(
                    options, Shaderc.shaderc_source_language_glsl);
            Shaderc.shaderc_compile_options_set_target_env(
                    options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_0);
            long result = Shaderc.shaderc_compile_into_spv(
                    compiler, glslSource, Shaderc.shaderc_glsl_compute_shader,
                    "superchunk.comp", "main", options);
            try {
                int status = Shaderc.shaderc_result_get_compilation_status(result);
                if (status != Shaderc.shaderc_compilation_status_success) {
                    throw new IllegalStateException("GLSL compile failed: "
                            + Shaderc.shaderc_result_get_error_message(result));
                }
                ByteBuffer bytes = Shaderc.shaderc_result_get_bytes(result);
                ByteBuffer copy = MemoryUtil.memAlloc(bytes.remaining());
                copy.put(bytes).flip();
                return copy;
            } finally {
                Shaderc.shaderc_result_release(result);
            }
        } finally {
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }

    /** Creates a storage buffer; creation order defines the binding index. */
    public Buffer createBuffer(long bytes) {
        if (closed) {
            throw new IllegalStateException("program is closed");
        }
        try (MemoryStack stack = stackPush()) {
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
                    .size(bytes)
                    .usage(VK_BUFFER_USAGE_STORAGE_BUFFER_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            LongBuffer pBuffer = stack.mallocLong(1);
            checkVk(vkCreateBuffer(device, bufferInfo, null, pBuffer), "vkCreateBuffer");
            long buffer = pBuffer.get(0);

            VkMemoryRequirements memReq = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, memReq);
            int type = VkComputeBackend.findMemoryType(memReq.memoryTypeBits(),
                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
                            | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT
                            | VK_MEMORY_PROPERTY_HOST_CACHED_BIT);
            if (type < 0) {
                type = VkComputeBackend.findMemoryType(memReq.memoryTypeBits(),
                        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            }
            if (type < 0) {
                vkDestroyBuffer(device, buffer, null);
                throw new IllegalStateException("no host-visible coherent memory type");
            }
            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
                    .allocationSize(memReq.size())
                    .memoryTypeIndex(type);
            LongBuffer pMemory = stack.mallocLong(1);
            checkVk(vkAllocateMemory(device, allocInfo, null, pMemory), "vkAllocateMemory");
            long memory = pMemory.get(0);
            checkVk(vkBindBufferMemory(device, buffer, memory, 0), "vkBindBufferMemory");
            PointerBuffer ppData = stack.mallocPointer(1);
            checkVk(vkMapMemory(device, memory, 0, bytes, 0, ppData), "vkMapMemory");
            Buffer b = new Buffer(buffer, memory, bytes, ppData.get(0));
            buffers.add(b);
            return b;
        }
    }

    /** Copies host data into a buffer (buffer memory is persistently mapped). */
    public void write(Buffer target, ByteBuffer src) {
        MemoryUtil.memCopy(MemoryUtil.memAddress(src), target.mappedAddress, src.remaining());
    }

    /** Copies a buffer's contents back to host memory. */
    public void read(Buffer source, ByteBuffer dst) {
        MemoryUtil.memCopy(source.mappedAddress, MemoryUtil.memAddress(dst), dst.remaining());
    }

    /** Updates this program's descriptor set bindings explicitly (supports shared buffers). */
    public void updateDescriptors(Buffer... bindings) {
        if (closed) {
            throw new IllegalStateException("program is closed");
        }
        try (MemoryStack stack = stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(bindings.length, stack);
            for (int i = 0; i < bindings.length; i++) {
                Buffer b = bindings[i];
                VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
                info.get(0)
                        .buffer(b.buffer)
                        .offset(0)
                        .range(b.size);
                writes.get(i)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .dstSet(descriptorSet)
                        .dstBinding(i)
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .pBufferInfo(info);
            }
            vkUpdateDescriptorSets(device, writes, null);
        }
    }

    /**
     * Dispatches {@code this} followed by a compute shader memory barrier and
     * {@code second} in a single command buffer and queue submission. Both
     * programs must have their descriptor sets already updated via
     * {@link #updateDescriptors}.
     */
    public void dispatchChained(int firstGroupsX, VkComputeProgram second, int secondGroupsX) {
        if (closed || second.closed) {
            throw new IllegalStateException("program is closed");
        }
        try (MemoryStack stack = stackPush()) {
            checkVk(vkResetCommandBuffer(reusableCmd, 0), "vkResetCommandBuffer");
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            checkVk(vkBeginCommandBuffer(reusableCmd, beginInfo), "vkBeginCommandBuffer");

            vkCmdBindPipeline(reusableCmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(reusableCmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout,
                    0, stack.longs(descriptorSet), null);
            vkCmdDispatch(reusableCmd, firstGroupsX, 1, 1);

            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
            barrier.get(0)
                    .sType(VK_STRUCTURE_TYPE_MEMORY_BARRIER)
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(reusableCmd,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0,
                    barrier, null, null);

            vkCmdBindPipeline(reusableCmd, VK_PIPELINE_BIND_POINT_COMPUTE, second.pipeline);
            vkCmdBindDescriptorSets(reusableCmd, VK_PIPELINE_BIND_POINT_COMPUTE, second.pipelineLayout,
                    0, stack.longs(second.descriptorSet), null);
            vkCmdDispatch(reusableCmd, secondGroupsX, 1, 1);

            checkVk(vkEndCommandBuffer(reusableCmd), "vkEndCommandBuffer");

            LongBuffer pFence = stack.longs(reusableFence);
            checkVk(vkResetFences(device, pFence), "vkResetFences");
            VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                    .pCommandBuffers(stack.pointers(reusableCmd));
            checkVk(vkQueueSubmit(VkComputeBackend.getQueue(), submit, reusableFence), "vkQueueSubmit");
            checkVk(vkWaitForFences(device, pFence, true, Long.MAX_VALUE), "vkWaitForFences");
        }
    }

    /**
     * Binds all created buffers in creation order and dispatches
     * {@code groupCountX} workgroups; returns after the queue fence
     * signals, so results are readable immediately afterwards.
     */
    public void dispatch(int groupCountX) {
        if (closed) {
            throw new IllegalStateException("program is closed");
        }
        try (MemoryStack stack = stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(buffers.size(), stack);
            for (int i = 0; i < buffers.size(); i++) {
                Buffer b = buffers.get(i);
                VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
                info.get(0)
                        .buffer(b.buffer)
                        .offset(0)
                        .range(b.size);
                writes.get(i)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .dstSet(descriptorSet)
                        .dstBinding(i)
                        .descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .pBufferInfo(info);
            }
            vkUpdateDescriptorSets(device, writes, null);

            VkCommandBufferAllocateInfo cmdAlloc = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO)
                    .commandPool(commandPool)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(1);
            PointerBuffer pCmd = stack.mallocPointer(1);
            checkVk(vkAllocateCommandBuffers(device, cmdAlloc, pCmd), "vkAllocateCommandBuffers");
            VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            checkVk(vkBeginCommandBuffer(cmd, beginInfo), "vkBeginCommandBuffer");
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout,
                    0, stack.longs(descriptorSet), null);
            vkCmdDispatch(cmd, groupCountX, 1, 1);
            checkVk(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");

            LongBuffer pFence = stack.mallocLong(1);
            checkVk(vkCreateFence(device, org.lwjgl.vulkan.VkFenceCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO), null, pFence), "vkCreateFence");
            long fence = pFence.get(0);
            try {
                VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
                        .pCommandBuffers(stack.pointers(cmd));
                checkVk(vkQueueSubmit(VkComputeBackend.getQueue(), submit, fence), "vkQueueSubmit");
                checkVk(vkWaitForFences(device, stack.longs(fence), true, Long.MAX_VALUE),
                        "vkWaitForFences");
            } finally {
                vkDestroyFence(device, fence, null);
                vkFreeCommandBuffers(device, commandPool, pCmd);
            }
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        vkDeviceWaitIdle(device);
        for (Buffer b : buffers) {
            if (b.mappedAddress != NULL) {
                vkUnmapMemory(device, b.memory);
            }
            vkDestroyBuffer(device, b.buffer, null);
            vkFreeMemory(device, b.memory, null);
        }
        buffers.clear();
        vkDestroyFence(device, reusableFence, null);
        vkDestroyCommandPool(device, commandPool, null);
        vkDestroyDescriptorPool(device, descriptorPool, null);
        vkDestroyPipeline(device, pipeline, null);
        vkDestroyPipelineLayout(device, pipelineLayout, null);
        vkDestroyDescriptorSetLayout(device, descriptorSetLayout, null);
        vkDestroyShaderModule(device, shaderModule, null);
    }

    private static void checkVk(int rc, String what) {
        if (rc != VK_SUCCESS) {
            throw new IllegalStateException(what + " failed with VkResult " + rc);
        }
    }
}
