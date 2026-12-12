package dev.superchunk.gpu;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opencl.CL;
import org.lwjgl.opencl.CLCapabilities;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.lwjgl.opencl.CL10.*;
import static org.lwjgl.opencl.CL12.CL_DEVICE_DOUBLE_FP_CONFIG;
import static org.lwjgl.opencl.CL12.CL_FP_CORRECTLY_ROUNDED_DIVIDE_SQRT;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/**
 * Static OpenCL backend manager for SuperChunk 1.12.2 (Cleanroom / LWJGL 3.4.1).
 *
 * <p>Adapted from upstream SuperChunk ({@code dev.superchunk.gpu.OpenCLBackend}).
 * All OpenCL calls are guarded so missing ICDs, headless machines, or driver errors degrade
 * cleanly to {@link #isAvailable()} == {@code false} without throwing.
 */
public final class OpenCLBackend {

    public static final Logger LOGGER = LogManager.getLogger("SuperChunk-GPU");

    private static volatile boolean available = false;
    private static volatile boolean fp32 = false;
    private static volatile boolean crDivideApplied = false;
    private static volatile String nvOptLevelFlag = null;
    private static GpuConfig config = GpuConfig.defaults();
    private static OpenCLDevice chosenDevice;
    private static long context = NULL;
    private static long commandQueue = NULL;

    private static final boolean CR_DIVIDE_ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.gpu.crDivide", "true"));
    private static final boolean ALLOW_CPU_DEVICE =
            Boolean.getBoolean("superchunk.gpu.allowCpuDevice");
    private static final String NV_OPT_LEVEL =
            System.getProperty("superchunk.gpu.nvOptLevel", "").trim();

    private OpenCLBackend() {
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
            ensureBindingsLoaded();
            List<OpenCLDevice> devices = enumerateGpuDevices();
            if (devices.isEmpty()) {
                LOGGER.warn("No OpenCL GPU devices found.");
                return;
            }
            OpenCLDevice picked = selectDevice(devices, config);
            if (picked == null) {
                LOGGER.warn("No OpenCL GPU matched desiredFp={} and deviceFilter='{}'.",
                        config.desiredFp().token(), config.deviceFilter());
                return;
            }

            try (MemoryStack stack = stackPush()) {
                PointerBuffer props = stack.mallocPointer(3);
                props.put(CL_CONTEXT_PLATFORM).put(picked.platform()).put(0).flip();
                IntBuffer err = stack.mallocInt(1);

                long ctx = clCreateContext(props, picked.device(), null, NULL, err);
                if (err.get(0) != CL_SUCCESS || ctx == NULL) {
                    LOGGER.warn("clCreateContext failed with error {}", err.get(0));
                    return;
                }

                long queue = clCreateCommandQueue(ctx, picked.device(), 0L, err);
                if (err.get(0) != CL_SUCCESS || queue == NULL) {
                    LOGGER.warn("clCreateCommandQueue failed with error {}", err.get(0));
                    clReleaseContext(ctx);
                    return;
                }

                chosenDevice = picked;
                context = ctx;
                commandQueue = queue;
                fp32 = config.desiredFp().useFp32(picked.fp64());
                crDivideApplied = fp32 && CR_DIVIDE_ENABLED && picked.crDivideFp32();
                nvOptLevelFlag = (picked.nvCompilerOptions() && !NV_OPT_LEVEL.isEmpty())
                        ? "-cl-nv-opt-level=" + NV_OPT_LEVEL
                        : null;
                available = true;
            }
        } catch (Throwable t) {
            LOGGER.warn("OpenCL initialization failed; continuing on CPU: {}", t.toString());
            shutdown();
        }
    }

    private static void ensureBindingsLoaded() {
        // Do NOT probe with CL.getFunctionProvider(): its return type changed in
        // LWJGL 3.4 (FunctionProvider -> FunctionProviderLocal), so a jar compiled
        // against 3.4.1 throws NoSuchMethodError on the LWJGL generation Cleanroom
        // 0.7.17 actually ships at runtime (q-superchunk-port-0222, found in the
        // q-0212 real-machine co-load run). CL.create() has a stable signature in
        // both generations and throws IllegalStateException when the bindings are
        // already created (by Cleanroom or another OpenCL user), which is exactly
        // the already-initialized case we want to accept.
        try {
            CL.create();
        } catch (IllegalStateException alreadyCreated) {
            // Bindings already alive; keep them shared across restarts/users.
        } catch (UnsupportedOperationException lwjglyStub) {
            // q-superchunk-port-0228: Cleanroom's LWJGLY 2.8.0 jar carries
            // LWJGL2-era org.lwjgl.opencl.* classes whose every method throws
            // UnsupportedOperationException ("not implemented by LWJGLY",
            // verified by javap on the shipped lwjgly-2.8.0.jar: CL.create /
            // CL10.clGetPlatformIDs are pure stubs). Reaching this catch means
            // the runtime resolved those stubs, i.e. the plain jar was deployed
            // on Cleanroom instead of the -all jar, whose shadow relocation
            // (dev.superchunk.shaded.org.lwjgl.opencl.*) carries the real
            // LWJGL3 bindings and never touches LWJGLY.
            //
            // q-superchunk-port-0228 (229): before giving up, try the
            // create-less route around the LWJGLY namespace entirely:
            // initialize the bundled shaded LWJGL3 bindings directly by
            // reflection. This covers deployments where the shaded classes
            // are present on the classpath alongside the plain classes
            // (e.g. both jars in mods/, or a dev run). In the -all jar this
            // branch is unreachable in practice, because there the direct
            // CL.create() above already resolves to the shaded class.
            if (tryInitShadedBindings()) {
                return;
            }
            // No shaded bindings either: this is the plain jar on
            // Cleanroom. Rethrow so init() degrades to CPU, but name the
            // cause precisely in the warn line.
            throw new IllegalStateException(
                    "LWJGLY stub OpenCL bindings resolved (plain jar on Cleanroom?); "
                            + "deploy the shaded -all jar so SuperChunk uses its bundled "
                            + "LWJGL3 OpenCL bindings: " + lwjglyStub.getMessage(),
                    lwjglyStub);
        }
    }

    /**
     * Initialize the shadow-relocated LWJGL3 OpenCL bindings
     * ({@code dev.superchunk.shaded.org.lwjgl.opencl.CL}) without going
     * through {@code org.lwjgl.opencl.CL.create()}, which Cleanroom's
     * LWJGLY stub intercepts. Reflection is used because the shaded class
     * does not exist on the compile classpath (it is produced by the
     * shadow relocation at packaging time).
     *
     * @return true if the shaded bindings are now created (or already were)
     */
    private static boolean tryInitShadedBindings() {
        final Class<?> shadedCl;
        try {
            shadedCl = Class.forName("dev.superchunk.shaded.org.lwjgl.opencl.CL");
        } catch (Throwable absent) {
            return false;
        }
        try {
            shadedCl.getMethod("create").invoke(null);
            LOGGER.info("OpenCL bindings initialized via bundled shaded LWJGL3 "
                    + "bindings (bypassed LWJGLY stub org.lwjgl.opencl.CL).");
            return true;
        } catch (java.lang.reflect.InvocationTargetException e) {
            // IllegalStateException("OpenCL has already been created.") from
            // the shaded create() is the already-initialized case: accept it,
            // mirroring the direct path above.
            if (e.getCause() instanceof IllegalStateException) {
                return true;
            }
            LOGGER.warn("Shaded OpenCL bindings present but create() failed: {}",
                    e.getCause() != null ? e.getCause().toString() : e.toString());
            return false;
        } catch (Throwable t) {
            LOGGER.warn("Shaded OpenCL bindings present but unusable: {}", t.toString());
            return false;
        }
    }

    public static synchronized void shutdown() {
        available = false;
        crDivideApplied = false;
        nvOptLevelFlag = null;
        try {
            CLProgramCache.clearMemory();
        } catch (Throwable ignored) {
        }
        if (commandQueue != NULL) {
            try {
                clFinish(commandQueue);
                clReleaseCommandQueue(commandQueue);
            } catch (Throwable ignored) {
            }
            commandQueue = NULL;
        }
        if (context != NULL) {
            try {
                clReleaseContext(context);
            } catch (Throwable ignored) {
            }
            context = NULL;
        }
        chosenDevice = null;
    }

    public static boolean isAvailable() {
        return available;
    }

    public static boolean isFp32() {
        return fp32;
    }

    public static boolean crDivideApplied() {
        return crDivideApplied;
    }

    public static String nvOptLevelFlag() {
        return nvOptLevelFlag;
    }

    public static OpenCLDevice getDevice() {
        return chosenDevice;
    }

    public static long getContext() {
        return context;
    }

    public static long getCommandQueue() {
        return commandQueue;
    }

    private static List<OpenCLDevice> enumerateGpuDevices() {
        List<OpenCLDevice> out = new ArrayList<>();
        try (MemoryStack stack = stackPush()) {
            IntBuffer numPlatformsBuf = stack.mallocInt(1);
            if (clGetPlatformIDs(null, numPlatformsBuf) != CL_SUCCESS || numPlatformsBuf.get(0) == 0) {
                return out;
            }
            PointerBuffer platforms = stack.mallocPointer(numPlatformsBuf.get(0));
            if (clGetPlatformIDs(platforms, (IntBuffer) null) != CL_SUCCESS) {
                return out;
            }

            for (int p = 0; p < platforms.capacity(); p++) {
                long platform = platforms.get(p);
                CLCapabilities platformCaps;
                try {
                    platformCaps = CL.createPlatformCapabilities(platform);
                } catch (Throwable t) {
                    // Some ICDs (e.g. Rusticl) throw "OpenCL error [-1]" from
                    // createPlatformCapabilities even though other platforms
                    // host usable devices. Skip only this platform instead of
                    // failing the whole enumeration (found 2026-12-05, UHD630
                    // + Rusticl co-resident environment).
                    LOGGER.warn("Skipping OpenCL platform {}: createPlatformCapabilities failed: {}",
                            platform, t.toString());
                    continue;
                }
                long deviceType = ALLOW_CPU_DEVICE
                        ? (CL_DEVICE_TYPE_GPU | CL_DEVICE_TYPE_CPU)
                        : CL_DEVICE_TYPE_GPU;
                IntBuffer numDevicesBuf = stack.mallocInt(1);
                int rc = clGetDeviceIDs(platform, deviceType, null, numDevicesBuf);
                if (rc != CL_SUCCESS || numDevicesBuf.get(0) == 0) {
                    continue;
                }
                PointerBuffer devices = stack.mallocPointer(numDevicesBuf.get(0));
                if (clGetDeviceIDs(platform, deviceType, devices, (IntBuffer) null) != CL_SUCCESS) {
                    continue;
                }
                for (int d = 0; d < devices.capacity(); d++) {
                    long device = devices.get(d);
                    CLCapabilities devCaps;
                    try {
                        devCaps = CL.createDeviceCapabilities(device, platformCaps);
                    } catch (Throwable t) {
                        LOGGER.warn("Skipping OpenCL device {} on platform {}: "
                                + "createDeviceCapabilities failed: {}", device, platform, t.toString());
                        continue;
                    }
                    String name = queryDeviceString(device, CL_DEVICE_NAME);
                    String vendor = queryDeviceString(device, CL_DEVICE_VENDOR);
                    String version = queryDeviceString(device, CL_DEVICE_VERSION);
                    String driver = queryDeviceString(device, CL_DRIVER_VERSION);
                    String extensions = queryDeviceString(device, CL_DEVICE_EXTENSIONS);
                    int cu = queryDeviceInt(device, CL_DEVICE_MAX_COMPUTE_UNITS);
                    long globalMem = queryDeviceLong(device, CL_DEVICE_GLOBAL_MEM_SIZE);
                    long doubleCfg = queryDeviceLong(device, CL_DEVICE_DOUBLE_FP_CONFIG);
                    long singleCfg = queryDeviceLong(device, CL_DEVICE_SINGLE_FP_CONFIG);

                    boolean hasFp64 = doubleCfg != 0L || extensions.contains("cl_khr_fp64") || devCaps.cl_khr_fp64;
                    boolean hasCrDivide = (singleCfg & CL_FP_CORRECTLY_ROUNDED_DIVIDE_SQRT) != 0L;
                    boolean hasNvOpt = extensions.contains("cl_nv_compiler_options");

                    out.add(new OpenCLDevice(
                            platform, device, name, vendor, version, driver,
                            cu, globalMem, hasFp64, hasCrDivide, hasNvOpt
                    ));
                }
            }
        }
        return out;
    }

    private static OpenCLDevice selectDevice(List<OpenCLDevice> devices, GpuConfig cfg) {
        String filter = cfg.deviceFilter() == null ? "" : cfg.deviceFilter().trim().toLowerCase(Locale.ROOT);
        List<OpenCLDevice> filtered = new ArrayList<>();
        for (OpenCLDevice dev : devices) {
            if (filter.isEmpty() || dev.name().toLowerCase(Locale.ROOT).contains(filter)) {
                filtered.add(dev);
            }
        }
        if (filtered.isEmpty()) {
            return null;
        }
        if (cfg.desiredFp() == FpMode.FP64) {
            for (OpenCLDevice dev : filtered) {
                if (dev.fp64()) {
                    return dev;
                }
            }
            return null;
        }
        if (cfg.desiredFp().prefersFp64Device()) {
            for (OpenCLDevice dev : filtered) {
                if (dev.fp64()) {
                    return dev;
                }
            }
        }
        return filtered.get(0);
    }

    private static String queryDeviceString(long device, int param) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer sizeBuf = stack.mallocPointer(1);
            if (clGetDeviceInfo(device, param, (ByteBuffer) null, sizeBuf) != CL_SUCCESS) {
                return "";
            }
            int size = (int) sizeBuf.get(0);
            if (size <= 1) {
                return "";
            }
            ByteBuffer buf = stack.malloc(size);
            if (clGetDeviceInfo(device, param, buf, null) != CL_SUCCESS) {
                return "";
            }
            return memUTF8(buf, size - 1).trim();
        }
    }

    private static int queryDeviceInt(long device, int param) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer buf = stack.mallocInt(1);
            if (clGetDeviceInfo(device, param, buf, null) != CL_SUCCESS) {
                return 0;
            }
            return buf.get(0);
        }
    }

    private static long queryDeviceLong(long device, int param) {
        try (MemoryStack stack = stackPush()) {
            LongBuffer buf = stack.mallocLong(1);
            if (clGetDeviceInfo(device, param, buf, null) != CL_SUCCESS) {
                return 0L;
            }
            return buf.get(0);
        }
    }
}
