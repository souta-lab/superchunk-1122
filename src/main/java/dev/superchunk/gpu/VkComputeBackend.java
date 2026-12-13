package dev.superchunk.gpu;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Locale;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Static Vulkan-compute backend manager (migration design
 * q-superchunk-port-0214, first implementation q-superchunk-port-0215;
 * sole GPU backend since the OpenCL retirement, q-superchunk-port-0216).
 *
 * <p>Standalone bootstrap: creates its own instance and a compute-only
 * logical device. It deliberately does <b>not</b> share a {@code VkDevice}
 * with a rendering owner (e.g. Facet): a separate logical device on the
 * same physical device keeps device-lost / recreation lifecycles isolated
 * (design §4).
 *
 * <p>Degrade contract: any failure
 * (no loader, no ICD, no compute queue, missing shaderFloat64 when FP64
 * is required) leaves {@link #isAvailable()} == {@code false} and never
 * throws to the caller.
 */
public final class VkComputeBackend {

    public static final Logger LOGGER = LogManager.getLogger("SuperChunk-GPU-VK");

    private static volatile boolean available = false;
    private static volatile boolean fp64 = false;
    private static GpuConfig config = GpuConfig.defaults();

    private static VkInstance instance;
    private static VkPhysicalDevice physicalDevice;
    private static VkDevice device;
    private static VkQueue queue;
    private static int queueFamilyIndex = -1;
    private static String deviceName = "";

    private VkComputeBackend() {
    }

    /** The config the backend was initialised with (defaults before init). */
    public static GpuConfig config() {
        return config;
    }

    public static synchronized void init(GpuConfig cfg) {
        if (available) {
            return;
        }
        config = cfg != null ? cfg : GpuConfig.defaults();
        if (!config.enabled()) {
            return;
        }
        try {
            try (MemoryStack stack = stackPush()) {
                VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_APPLICATION_INFO)
                        .apiVersion(VK_API_VERSION_1_0);
                VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO)
                        .pApplicationInfo(appInfo);
                PointerBuffer ppInstance = stack.mallocPointer(1);
                int rc = vkCreateInstance(createInfo, null, ppInstance);
                if (rc != VK_SUCCESS) {
                    LOGGER.warn("vkCreateInstance failed with {}", rc);
                    return;
                }
                instance = new VkInstance(ppInstance.get(0), createInfo);

                IntBuffer count = stack.mallocInt(1);
                rc = vkEnumeratePhysicalDevices(instance, count, null);
                if (rc != VK_SUCCESS || count.get(0) == 0) {
                    LOGGER.warn("No Vulkan physical devices (rc={}).", rc);
                    shutdown();
                    return;
                }
                PointerBuffer devices = stack.mallocPointer(count.get(0));
                vkEnumeratePhysicalDevices(instance, count, devices);

                String filter = config.deviceFilter() == null
                        ? "" : config.deviceFilter().trim().toLowerCase(Locale.ROOT);
                boolean needFp64 = config.desiredFp() == FpMode.FP64;

                VkPhysicalDevice picked = null;
                int pickedFamily = -1;
                boolean pickedFp64 = false;
                int pickedScore = -1;
                for (int i = 0; i < devices.capacity(); i++) {
                    VkPhysicalDevice pd = new VkPhysicalDevice(devices.get(i), instance);
                    VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
                    vkGetPhysicalDeviceProperties(pd, props);
                    String name = props.deviceNameString();
                    if (!filter.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(filter)) {
                        continue;
                    }
                    VkPhysicalDeviceFeatures feats = VkPhysicalDeviceFeatures.calloc(stack);
                    vkGetPhysicalDeviceFeatures(pd, feats);
                    boolean hasFp64 = feats.shaderFloat64();
                    if (needFp64 && !hasFp64) {
                        continue;
                    }
                    int family = findComputeQueueFamily(pd, stack);
                    if (family < 0) {
                        continue;
                    }
                    // Prefer fp64-capable, then discrete GPUs (mirrors the
                    // the retired OpenCL backend's fp64-first selection, design §3).
                    int score = (hasFp64 ? 2 : 0)
                            + (props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU ? 1 : 0);
                    if (score > pickedScore) {
                        picked = pd;
                        pickedFamily = family;
                        pickedFp64 = hasFp64;
                        pickedScore = score;
                        deviceName = name;
                    }
                }
                if (picked == null) {
                    LOGGER.warn("No Vulkan device matched filter='{}' fp={}.",
                            config.deviceFilter(), config.desiredFp().token());
                    shutdown();
                    return;
                }

                FloatBuffer priorities = stack.floats(1.0f);
                VkDeviceQueueCreateInfo.Buffer queueInfo = VkDeviceQueueCreateInfo.calloc(1, stack);
                queueInfo.get(0)
                        .sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO)
                        .queueFamilyIndex(pickedFamily)
                        .pQueuePriorities(priorities);
                VkPhysicalDeviceFeatures enabled = VkPhysicalDeviceFeatures.calloc(stack)
                        .shaderFloat64(pickedFp64);
                VkDeviceCreateInfo deviceInfo = VkDeviceCreateInfo.calloc(stack)
                        .sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO)
                        .pQueueCreateInfos(queueInfo)
                        .pEnabledFeatures(enabled);
                PointerBuffer ppDevice = stack.mallocPointer(1);
                rc = vkCreateDevice(picked, deviceInfo, null, ppDevice);
                if (rc != VK_SUCCESS) {
                    LOGGER.warn("vkCreateDevice failed with {}", rc);
                    shutdown();
                    return;
                }
                physicalDevice = picked;
                device = new VkDevice(ppDevice.get(0), picked, deviceInfo);
                queueFamilyIndex = pickedFamily;
                PointerBuffer ppQueue = stack.mallocPointer(1);
                vkGetDeviceQueue(device, queueFamilyIndex, 0, ppQueue);
                queue = new VkQueue(ppQueue.get(0), device);
                fp64 = pickedFp64;
                available = true;
                LOGGER.info("Vulkan compute device: {} (fp64={}, queueFamily={})",
                        deviceName, fp64, queueFamilyIndex);
            }
        } catch (Throwable t) {
            LOGGER.warn("Vulkan compute initialization failed; continuing on CPU: {}", t.toString());
            shutdown();
        }
    }

    private static int findComputeQueueFamily(VkPhysicalDevice pd, MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        vkGetPhysicalDeviceQueueFamilyProperties(pd, count, null);
        if (count.get(0) == 0) {
            return -1;
        }
        VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(count.get(0), stack);
        vkGetPhysicalDeviceQueueFamilyProperties(pd, count, families);
        for (int i = 0; i < count.get(0); i++) {
            if ((families.get(i).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0) {
                return i;
            }
        }
        return -1;
    }

    public static synchronized void shutdown() {
        available = false;
        fp64 = false;
        if (device != null) {
            try {
                vkDeviceWaitIdle(device);
                vkDestroyDevice(device, null);
            } catch (Throwable ignored) {
            }
            device = null;
        }
        if (instance != null) {
            try {
                vkDestroyInstance(instance, null);
            } catch (Throwable ignored) {
            }
            instance = null;
        }
        physicalDevice = null;
        queue = null;
        queueFamilyIndex = -1;
        deviceName = "";
    }

    public static boolean isAvailable() {
        return available;
    }

    /** Whether the logical device was created with shaderFloat64 enabled. */
    public static boolean isFp64() {
        return fp64;
    }

    public static String deviceName() {
        return deviceName;
    }

    public static VkDevice getDevice() {
        return device;
    }

    public static VkPhysicalDevice getPhysicalDevice() {
        return physicalDevice;
    }

    public static VkQueue getQueue() {
        return queue;
    }

    public static int getQueueFamilyIndex() {
        return queueFamilyIndex;
    }

    /** Finds a memory type index satisfying the filter and property bits, or -1. */
    public static int findMemoryType(int typeFilter, int properties) {
        try (MemoryStack stack = stackPush()) {
            org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties memProps =
                    org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
            for (int i = 0; i < memProps.memoryTypeCount(); i++) {
                if ((typeFilter & (1 << i)) != 0
                        && (memProps.memoryTypes(i).propertyFlags() & properties) == properties) {
                    return i;
                }
            }
        }
        return -1;
    }
}
