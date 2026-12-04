package dev.superchunk.gpu;

import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opencl.CL10;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.lwjgl.opencl.CL10.*;
import static org.lwjgl.opencl.CL11.CL_KERNEL_PREFERRED_WORK_GROUP_SIZE_MULTIPLE;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/**
 * Thin wrapper around an OpenCL {@code cl_program} for SuperChunk 1.12.2.
 *
 * <p>Ported and streamlined from upstream SuperChunk ({@code dev.superchunk.gpu.CLProgram}).
 * Supports refcounted cache sharing (with double-free protection), binary extraction/reloading
 * for {@link CLProgramCache}, per-thread command queues, buffer allocation/transfer, and 1D
 * NDRange dispatch.
 */
public final class CLProgram implements AutoCloseable {

    private static final Logger LOGGER = OpenCLBackend.LOGGER;

    private static final String CR_DIVIDE_FLAG = "-cl-fp32-correctly-rounded-divide-sqrt";
    private static final String OPT_DISABLE_FLAG = "-cl-opt-disable";
    private static final String NV_VERBOSE_FLAG = "-cl-nv-verbose";

    private static final boolean OPT_DISABLE = Boolean.getBoolean("superchunk.gpu.clOptDisable");
    private static final boolean NV_VERBOSE = Boolean.getBoolean("superchunk.gpu.nvVerbose");
    private static final String MAX_REG_COUNT = System.getProperty("superchunk.gpu.maxRegCount", "").trim();

    private static final long LOCAL_SIZE = parseLocalSize(System.getProperty("superchunk.gpu.localSize", "auto"));
    private static final ConcurrentHashMap<Long, Long> LOCAL_BY_KERNEL = new ConcurrentHashMap<>();

    private final long context;
    private final long queue;
    private final long device;
    private final long program;

    private final AtomicInteger refCount = new AtomicInteger(-1);
    private final AtomicBoolean released = new AtomicBoolean(false);

    private CLProgram(long context, long queue, long device, long program) {
        this.context = context;
        this.queue = queue;
        this.device = device;
        this.program = program;
    }

    /**
     * Single build-options choke point: normalizes caller options and appends session-level
     * device/diagnostic flags. Idempotent, so it is safe to run in both {@link CLProgramCache}
     * (before hashing) and {@link #build(String, String)} / {@link #buildFromBinary(byte[], String)}.
     */
    public static String effectiveOptions(String options) {
        StringBuilder sb = new StringBuilder(options == null ? "" : options.trim());
        addFlag(sb, OpenCLBackend.crDivideApplied(), CR_DIVIDE_FLAG);
        addFlag(sb, OPT_DISABLE, OPT_DISABLE_FLAG);
        String nvOptLevel = OpenCLBackend.nvOptLevelFlag();
        addFlag(sb, nvOptLevel != null, nvOptLevel);
        addFlag(sb, NV_VERBOSE, NV_VERBOSE_FLAG);
        addFlag(sb, !MAX_REG_COUNT.isEmpty(), "-cl-nv-maxrregcount=" + MAX_REG_COUNT);
        return sb.toString();
    }

    private static void addFlag(StringBuilder sb, boolean on, String flag) {
        if (!on || flag == null || flag.isEmpty() || sb.indexOf(flag) >= 0) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append(' ');
        }
        sb.append(flag);
    }

    void markShared(int initial) {
        refCount.set(initial);
    }

    boolean retain() {
        for (;;) {
            int c = refCount.get();
            if (c < 0) {
                return true;
            }
            if (c == 0) {
                return false;
            }
            if (refCount.compareAndSet(c, c + 1)) {
                return true;
            }
        }
    }

    public static CLProgram build(String source) {
        return build(source, "");
    }

    public static CLProgram build(String source, String options) {
        if (!OpenCLBackend.isAvailable()) {
            LOGGER.warn("CLProgram.build called while OpenCL backend is unavailable.");
            return null;
        }
        long context = OpenCLBackend.getContext();
        long queue = OpenCLBackend.getCommandQueue();
        long device = OpenCLBackend.getDevice().device();
        long program = NULL;
        String opts = effectiveOptions(options);

        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            program = clCreateProgramWithSource(context, source, err);
            checkCL(err.get(0));

            int buildResult = clBuildProgram(program, device, opts, null, NULL);
            if (buildResult != CL_SUCCESS) {
                LOGGER.error("clBuildProgram failed ({}):\n{}", buildResult, fetchBuildLog(program, device));
                clReleaseProgram(program);
                return null;
            }
            if (NV_VERBOSE) {
                LOGGER.info("[nv-verbose] build log ({} chars, opts='{}'):\n{}",
                        source.length(), opts, fetchBuildLog(program, device));
            }
            return new CLProgram(context, queue, device, program);
        } catch (Throwable t) {
            LOGGER.error("CLProgram.build threw an exception", t);
            if (program != NULL) {
                try {
                    clReleaseProgram(program);
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    public static CLProgram buildFromBinary(byte[] binary, String options) {
        if (!OpenCLBackend.isAvailable() || binary == null || binary.length == 0) {
            return null;
        }
        long context = OpenCLBackend.getContext();
        long queue = OpenCLBackend.getCommandQueue();
        long device = OpenCLBackend.getDevice().device();
        long program = NULL;
        ByteBuffer bin = null;
        try (MemoryStack stack = stackPush()) {
            bin = MemoryUtil.memAlloc(binary.length);
            bin.put(binary).flip();
            PointerBuffer devices = stack.mallocPointer(1).put(0, device);
            IntBuffer binStatus = stack.mallocInt(1);
            IntBuffer err = stack.mallocInt(1);

            program = clCreateProgramWithBinary(context, devices, new ByteBuffer[]{bin}, binStatus, err);
            if (err.get(0) != CL_SUCCESS || binStatus.get(0) != CL_SUCCESS || program == NULL) {
                if (program != NULL) {
                    clReleaseProgram(program);
                }
                return null;
            }
            int buildResult = clBuildProgram(program, device, effectiveOptions(options), null, NULL);
            if (buildResult != CL_SUCCESS) {
                clReleaseProgram(program);
                return null;
            }
            return new CLProgram(context, queue, device, program);
        } catch (Throwable t) {
            LOGGER.debug("buildFromBinary failed; will recompile from source: {}", t.toString());
            if (program != NULL) {
                try {
                    clReleaseProgram(program);
                } catch (Throwable ignored) {
                }
            }
            return null;
        } finally {
            if (bin != null) {
                MemoryUtil.memFree(bin);
            }
        }
    }

    public byte[] getBinary() {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer sizes = stack.mallocPointer(1);
            int rc = clGetProgramInfo(program, CL_PROGRAM_BINARY_SIZES, sizes, null);
            if (rc != CL_SUCCESS) {
                return null;
            }
            int size = (int) sizes.get(0);
            if (size <= 0) {
                return null;
            }
            ByteBuffer bin = MemoryUtil.memAlloc(size);
            try {
                PointerBuffer ptrs = stack.mallocPointer(1).put(0, MemoryUtil.memAddress(bin));
                rc = nclGetProgramInfo(program, CL_PROGRAM_BINARIES,
                        (long) ptrs.remaining() * Pointer.POINTER_SIZE, ptrs.address(), NULL);
                if (rc != CL_SUCCESS) {
                    return null;
                }
                byte[] out = new byte[size];
                bin.get(out);
                return out;
            } finally {
                MemoryUtil.memFree(bin);
            }
        } catch (Throwable t) {
            LOGGER.debug("getBinary failed: {}", t.toString());
            return null;
        }
    }

    private static String fetchBuildLog(long program, long device) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer sizeBuf = stack.mallocPointer(1);
            int rc = clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, (ByteBuffer) null, sizeBuf);
            if (rc != CL_SUCCESS) {
                return "(could not read build log: " + rc + ")";
            }
            int logSize = (int) sizeBuf.get(0);
            if (logSize <= 1) {
                return "";
            }
            ByteBuffer logBuf = MemoryUtil.memAlloc(logSize);
            try {
                rc = clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, logBuf, null);
                if (rc != CL_SUCCESS) {
                    return "(could not read build log: " + rc + ")";
                }
                return memUTF8(logBuf, logSize - 1);
            } finally {
                MemoryUtil.memFree(logBuf);
            }
        } catch (Throwable t) {
            return "(exception reading build log: " + t.getMessage() + ")";
        }
    }

    public long createQueue() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long q = clCreateCommandQueue(context, device, 0L, err);
            checkCL(err.get(0));
            return q;
        }
    }

    public static void releaseQueue(long q) {
        if (q != NULL) {
            try {
                clFinish(q);
                clReleaseCommandQueue(q);
            } catch (Throwable ignored) {
            }
        }
    }

    public long kernel(String name) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long kernel = clCreateKernel(program, name, err);
            checkCL(err.get(0));
            return kernel;
        }
    }

    public long createInputBuffer(ByteBuffer data) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR, data, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public long createInputBuffer(IntBuffer data) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR, data, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public long createInputBuffer(FloatBuffer data) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR, data, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public long createInputBuffer(DoubleBuffer data) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR, data, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public long createInputBuffer(LongBuffer data) {
        ByteBuffer bb = MemoryUtil.memByteBuffer(MemoryUtil.memAddress(data), data.remaining() * Long.BYTES);
        return createInputBuffer(bb);
    }

    public long createOutputBuffer(long bytes) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_WRITE_ONLY, bytes, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public long createReadWriteBuffer(long bytes) {
        try (MemoryStack stack = stackPush()) {
            IntBuffer err = stack.mallocInt(1);
            long mem = clCreateBuffer(context, CL_MEM_READ_WRITE, bytes, err);
            checkCL(err.get(0));
            return mem;
        }
    }

    public void setArgPointer(long kernel, int index, long mem) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer pb = stack.mallocPointer(1).put(0, mem);
            checkCL(clSetKernelArg(kernel, index, pb));
        }
    }

    public void setArgInt(long kernel, int index, int value) {
        try (MemoryStack stack = stackPush()) {
            checkCL(clSetKernelArg(kernel, index, stack.ints(value)));
        }
    }

    public void setArgShort(long kernel, int index, short value) {
        try (MemoryStack stack = stackPush()) {
            checkCL(clSetKernelArg(kernel, index, stack.shorts(value)));
        }
    }

    public void setArgFloat(long kernel, int index, float value) {
        try (MemoryStack stack = stackPush()) {
            checkCL(clSetKernelArg(kernel, index, stack.floats(value)));
        }
    }

    public void setArgDouble(long kernel, int index, double value) {
        try (MemoryStack stack = stackPush()) {
            checkCL(clSetKernelArg(kernel, index, stack.doubles(value)));
        }
    }

    public void setArgLong(long kernel, int index, long value) {
        try (MemoryStack stack = stackPush()) {
            checkCL(clSetKernelArg(kernel, index, stack.longs(value)));
        }
    }

    public void writeBuffer(long q, long mem, ByteBuffer src, boolean blocking) {
        checkCL(clEnqueueWriteBuffer(q, mem, blocking, 0L, src, null, null));
    }

    public void writeBuffer(long q, long mem, IntBuffer src, boolean blocking) {
        checkCL(clEnqueueWriteBuffer(q, mem, blocking, 0L, src, null, null));
    }

    public void writeBuffer(long q, long mem, FloatBuffer src, boolean blocking) {
        checkCL(clEnqueueWriteBuffer(q, mem, blocking, 0L, src, null, null));
    }

    public void writeBuffer(long q, long mem, DoubleBuffer src, boolean blocking) {
        checkCL(clEnqueueWriteBuffer(q, mem, blocking, 0L, src, null, null));
    }

    public void enqueue1D(long kernel, long globalWorkSize) {
        enqueue1D(queue, kernel, globalWorkSize);
    }

    public void enqueue1D(long q, long kernel, long globalWorkSize) {
        try (MemoryStack stack = stackPush()) {
            PointerBuffer gws = stack.pointers(globalWorkSize);
            long lwsVal = localSizeFor(kernel, globalWorkSize);
            PointerBuffer lws = lwsVal > 0L ? stack.pointers(lwsVal) : null;
            checkCL(clEnqueueNDRangeKernel(q, kernel, 1, null, gws, lws, null, null));
        }
    }

    public void readBuffer(long mem, DoubleBuffer dst) {
        readBuffer(queue, mem, dst);
    }

    public void readBuffer(long q, long mem, DoubleBuffer dst) {
        checkCL(clEnqueueReadBuffer(q, mem, true, 0L, dst, null, null));
    }

    public void readBuffer(long mem, FloatBuffer dst) {
        readBuffer(queue, mem, dst);
    }

    public void readBuffer(long q, long mem, FloatBuffer dst) {
        checkCL(clEnqueueReadBuffer(q, mem, true, 0L, dst, null, null));
    }

    public void readBuffer(long q, long mem, ShortBuffer dst) {
        checkCL(clEnqueueReadBuffer(q, mem, true, 0L, dst, null, null));
    }

    public void readBuffer(long q, long mem, ByteBuffer dst) {
        checkCL(clEnqueueReadBuffer(q, mem, true, 0L, dst, null, null));
    }

    public void finish() {
        finish(queue);
    }

    public void finish(long q) {
        checkCL(CL10.clFinish(q));
    }

    public static void releaseMem(long mem) {
        if (mem != NULL) {
            try {
                clReleaseMemObject(mem);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void releaseKernel(long kernel) {
        if (kernel != NULL) {
            LOCAL_BY_KERNEL.remove(kernel);
            try {
                clReleaseKernel(kernel);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void close() {
        int rc = refCount.get();
        if (rc >= 0) {
            int n = refCount.decrementAndGet();
            if (n > 0) {
                return;
            }
            if (n < 0) {
                refCount.set(0);
                return;
            }
        }
        if (released.compareAndSet(false, true) && program != NULL) {
            try {
                clReleaseProgram(program);
            } catch (Throwable ignored) {
            }
        }
    }

    private long localSizeFor(long kernel, long globalWorkSize) {
        if (LOCAL_SIZE == 0L || kernel == NULL) {
            return 0L;
        }
        long local = LOCAL_BY_KERNEL.computeIfAbsent(kernel, k -> {
            if (LOCAL_SIZE > 0L) {
                return LOCAL_SIZE;
            }
            try (MemoryStack stack = stackPush()) {
                PointerBuffer p = stack.mallocPointer(1);
                int rc = clGetKernelWorkGroupInfo(k, device, CL_KERNEL_PREFERRED_WORK_GROUP_SIZE_MULTIPLE, p, null);
                long pref = (rc == CL_SUCCESS) ? p.get(0) : 32L;
                return Math.max(32L, pref);
            } catch (Throwable t) {
                return 0L;
            }
        });
        if (local <= 0L || (globalWorkSize % local) != 0L) {
            return 0L;
        }
        return local;
    }

    private static long parseLocalSize(String v) {
        if (v == null || v.isBlank() || "auto".equalsIgnoreCase(v.trim())) {
            return -1L;
        }
        try {
            return Math.max(0L, Long.parseLong(v.trim()));
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    public static void checkCL(int errcode) {
        if (errcode != CL_SUCCESS) {
            throw new CLException(errcode);
        }
    }

    public static final class CLException extends RuntimeException {
        public final int code;

        public CLException(int code) {
            super("OpenCL error " + code);
            this.code = code;
        }
    }
}
