package dev.superchunk.worldgen;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ThreadLocalIntCacheTest {

    @AfterEach
    void tearDown() {
        ThreadLocalIntCache.clearThreadState();
    }

    @Test
    void smallArraysAre256AndReusedAfterReset() {
        int[] first = ThreadLocalIntCache.getIntCache(100);
        assertEquals(256, first.length);
        ThreadLocalIntCache.resetIntCache();
        int[] second = ThreadLocalIntCache.getIntCache(100);
        assertSame(first, second, "reset must return the small array to the free pool for reuse");
    }

    @Test
    void largeArraysGrowToRequestedSize() {
        int[] large = ThreadLocalIntCache.getIntCache(1024);
        assertEquals(1024, large.length);
        int[] large2 = ThreadLocalIntCache.getIntCache(512);
        assertEquals(1024, large2.length, "large pool keeps the grown cache size, like vanilla");
        assertNotSame(large, large2);
    }

    @Test
    void poolsAreIsolatedPerThread() throws Exception {
        int[] mainThreadArray = ThreadLocalIntCache.getIntCache(64);
        AtomicReference<int[]> other = new AtomicReference<>();
        Thread thread = new Thread(() -> other.set(ThreadLocalIntCache.getIntCache(64)));
        thread.start();
        thread.join();
        assertNotSame(mainThreadArray, other.get(),
                "each thread must own an independent pool (no shared static state)");
    }

    @Test
    void cacheSizesReportVanillaFormat() {
        ThreadLocalIntCache.getIntCache(64);
        assertEquals("cache: 0, tcache: 0, allocated: 0, tallocated: 1",
                ThreadLocalIntCache.getCacheSizes());
    }
}
