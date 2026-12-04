package dev.superchunk.gpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CLProgramCacheTest {

    @Test
    void effectiveOptionsIsIdempotent() {
        String once = CLProgram.effectiveOptions("-DUSE_FP32");
        String twice = CLProgram.effectiveOptions(once);
        assertEquals(once, twice);
        assertTrue(once.contains("-DUSE_FP32"));
    }

    @Test
    void cacheKeyDependsOnDeviceOptionsAndSource() {
        String k1 = CLProgramCache.computeCacheKey("RTX3070|CL3.0|560.1", "", "__kernel void a(){}");
        String k2 = CLProgramCache.computeCacheKey("RTX3070|CL3.0|560.2", "", "__kernel void a(){}");
        String k3 = CLProgramCache.computeCacheKey("RTX3070|CL3.0|560.1", "-DUSE_FP32", "__kernel void a(){}");
        String k4 = CLProgramCache.computeCacheKey("RTX3070|CL3.0|560.1", "", "__kernel void b(){}");

        assertEquals(64, k1.length());
        assertNotEquals(k1, k2, "driver change must invalidate cache key");
        assertNotEquals(k1, k3, "build option change must invalidate cache key");
        assertNotEquals(k1, k4, "source change must invalidate cache key");
        assertEquals(k1, CLProgramCache.computeCacheKey("RTX3070|CL3.0|560.1", "", "__kernel void a(){}"));
    }

    @Test
    void gracefulNullWhenOpenCLUnavailable(@TempDir Path tempDir) {
        OpenCLBackend.shutdown();
        CLProgramCache.setCacheDir(tempDir);
        try {
            assertNull(CLProgramCache.getOrBuild("__kernel void noop() {}", ""));
            assertEquals(0, CLProgramCache.cachedCount());
        } finally {
            CLProgramCache.clearMemory();
        }
    }
}
