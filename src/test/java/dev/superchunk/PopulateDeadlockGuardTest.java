package dev.superchunk;

import dev.superchunk.worldgen.ChunkRegionLock;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0525: pins the fix for the AB-BA deadlock captured in
 * qp-sc0524-0459 (jstack-0519.txt), where a worker inside
 * {@code ChunkSystem.runPopulate} (holding its region stripes and a
 * vanilla StructureStart monitor) helped a nested populate that blocked
 * in {@code ChunkRegionLock.lockRegion} on stripes whose holder was
 * waiting for that same structure monitor.
 *
 * <p>The fix relies on two properties, both pinned here:
 * <ul>
 *   <li>{@link ChunkRegionLock#tryLockRegion} never blocks: it returns
 *       {@code null} when a foreign thread holds any stripe of the
 *       region, and succeeds re-entrantly for stripes the calling
 *       thread already holds.</li>
 *   <li>{@code ChunkSystem} carries the nested-populate guard
 *       (POPULATE_EXECUTING) that routes nested populates through
 *       tryLock and defers them with a StatusAbortException instead of
 *       blocking.</li>
 * </ul>
 */
class PopulateDeadlockGuardTest {

    @Test
    void tryLockRegionReturnsNullWhileForeignThreadHoldsRegion() throws Exception {
        ChunkRegionLock lock = new ChunkRegionLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> holderError = new AtomicReference<>();
        Thread holder = new Thread(() -> {
            int[] stripes = lock.lockRegion(0, 0);
            held.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    holderError.set(new AssertionError("holder was never released"));
                }
            } catch (InterruptedException e) {
                holderError.set(e);
            } finally {
                lock.unlockRegion(stripes);
            }
        });
        holder.start();
        assertTrue(held.await(10, TimeUnit.SECONDS), "holder thread must acquire its region");

        // Overlapping neighbourhood (centre 1,0 shares stripes with 0,0):
        // must fail fast, never block.
        assertNull(lock.tryLockRegion(1, 0),
                "tryLockRegion must return null for a region held by another thread");
        // Disjoint neighbourhood (centre 3,0 is >= 3 chunks away in x):
        // must succeed even while the first region is held.
        int[] disjoint = lock.tryLockRegion(3, 0);
        assertNotNull(disjoint, "tryLockRegion must succeed for a disjoint region");
        lock.unlockRegion(disjoint);

        release.countDown();
        holder.join(10_000);
        assertNull(holderError.get(), "holder thread must finish cleanly");

        int[] after = lock.tryLockRegion(1, 0);
        assertNotNull(after, "tryLockRegion must succeed once the holder released the region");
        lock.unlockRegion(after);
    }

    @Test
    void tryLockRegionIsReentrantForTheHoldingThread() {
        ChunkRegionLock lock = new ChunkRegionLock();
        int[] outer = lock.lockRegion(0, 0);
        try {
            // A nested populate for an overlapping chunk on the same
            // thread (its outer populate holds the stripes) must not
            // self-deadlock: ReentrantLock stripes re-acquire.
            int[] nested = lock.tryLockRegion(1, 0);
            assertNotNull(nested, "tryLockRegion must succeed re-entrantly on the holding thread");
            lock.unlockRegion(nested);
        } finally {
            lock.unlockRegion(outer);
        }
    }

    @Test
    void chunkSystemCarriesNestedPopulateGuard() throws IOException {
        String pool = classPool(
                "dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem");
        assertTrue(pool.contains("POPULATE_EXECUTING"),
                "ChunkSystem must track populate-body execution per thread (q-0525 guard)");
        assertTrue(pool.contains("tryLockRegion"),
                "ChunkSystem must acquire the populate region via tryLockRegion for nested populates");
        assertTrue(pool.contains("deferred: region busy"),
                "ChunkSystem must defer a nested populate whose region is busy instead of blocking");
        assertTrue(pool.contains("STAT_POPULATE_NESTED_DEFERRALS"),
                "ChunkSystem must count nested-populate deferrals for /sc diagnostics");
    }

    private static String classPool(String className) throws IOException {
        byte[] bytes = readClasspathBytes("/" + className.replace('.', '/') + ".class");
        // ISO-8859-1 maps bytes 1:1 to chars, so ASCII constant-pool
        // UTF-8 entries stay searchable as substrings.
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] readClasspathBytes(String path) throws IOException {
        InputStream in = PopulateDeadlockGuardTest.class.getResourceAsStream(path);
        assertNotNull(in, "classpath resource not found: " + path);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
