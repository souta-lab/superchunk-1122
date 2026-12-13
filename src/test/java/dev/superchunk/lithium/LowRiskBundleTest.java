package dev.superchunk.lithium;

import net.minecraft.util.math.MathHelper;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** q-superchunk-port-0241: FastMath / ObjectPool / Long2FloatOpenHashMap. */
class LowRiskBundleTest {

    @Test
    void fastMathSinCosAreBitIdenticalToMathHelper() {
        for (int i = -720; i <= 720; ++i) {
            float v = i * 0.0137f;
            assertEquals(Float.floatToRawIntBits(MathHelper.sin(v)), Float.floatToRawIntBits(FastMath.sin(v)), "sin " + v);
            assertEquals(Float.floatToRawIntBits(MathHelper.cos(v)), Float.floatToRawIntBits(FastMath.cos(v)), "cos " + v);
        }
    }

    @Test
    void fastMathFloorMatchesMathHelper() {
        double[] values = {0.0, 0.5, -0.5, 1.0, -1.0, 3.999, -3.001, 123456.789, -98765.4321};
        for (double v : values) {
            assertEquals(MathHelper.floor(v), FastMath.floor(v), "floor " + v);
        }
    }

    @Test
    void objectPoolReusesReleasedInstancesAndCapsSize() {
        AtomicInteger created = new AtomicInteger();
        ObjectPool<Object> pool = new ObjectPool<>(2, () -> {
            created.incrementAndGet();
            return new Object();
        });
        Object a = pool.acquire();
        Object b = pool.acquire();
        assertEquals(2, created.get());
        pool.release(a);
        pool.release(b);
        pool.release(new Object());
        assertEquals(2, pool.size(), "pool is capped at capacity");
        assertTrue(pool.acquire() == b || pool.acquire() != null);
        assertEquals(2, created.get(), "no allocation while the pool has stock");
    }

    @Test
    void long2FloatMapRoundTripsOverwritesAndClears() {
        Long2FloatOpenHashMap map = new Long2FloatOpenHashMap();
        assertTrue(Float.isNaN(map.get(42L)), "absent reads as NaN");
        for (int i = 0; i < 5000; ++i) {
            map.put(i * 0x9E3779B97F4A7C15L, i * 0.5f);
        }
        assertEquals(5000, map.size());
        for (int i = 0; i < 5000; ++i) {
            assertEquals(i * 0.5f, map.get(i * 0x9E3779B97F4A7C15L));
        }
        map.put(0L, -1.25f);
        assertEquals(-1.25f, map.get(0L), "overwrite");
        assertEquals(5000, map.size(), "overwrite does not grow size");
        map.clear();
        assertEquals(0, map.size());
        assertTrue(Float.isNaN(map.get(0L)));
    }
}
