package dev.superchunk.worldgen;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FastRandomTest {

    @Test
    void bitExactParityWithJavaUtilRandom() {
        long[] seeds = {0L, 1L, -1L, 0x1234_5678_9ABC_DEF0L, -987654321L};
        for (long seed : seeds) {
            Random ref = new Random(seed);
            FastRandom fast = new FastRandom(seed);

            for (int i = 0; i < 2000; i++) {
                assertEquals(ref.nextInt(), fast.nextInt(), "nextInt mismatch at " + i);
                assertEquals(ref.nextInt(16), fast.nextInt(16), "nextInt(16) mismatch at " + i);
                assertEquals(ref.nextInt(17), fast.nextInt(17), "nextInt(17) mismatch at " + i);
                assertEquals(ref.nextLong(), fast.nextLong(), "nextLong mismatch at " + i);
                assertEquals(Float.floatToRawIntBits(ref.nextFloat()),
                        Float.floatToRawIntBits(fast.nextFloat()), "nextFloat mismatch at " + i);
                assertEquals(Double.doubleToRawLongBits(ref.nextDouble()),
                        Double.doubleToRawLongBits(fast.nextDouble()), "nextDouble mismatch at " + i);
                assertEquals(ref.nextBoolean(), fast.nextBoolean(), "nextBoolean mismatch at " + i);
                assertEquals(Double.doubleToRawLongBits(ref.nextGaussian()),
                        Double.doubleToRawLongBits(fast.nextGaussian()), "nextGaussian mismatch at " + i);
            }

            ref.setSeed(seed ^ 0xCAFEBABEL);
            fast.setSeed(seed ^ 0xCAFEBABEL);
            assertEquals(ref.nextLong(), fast.nextLong());
            assertEquals(Double.doubleToRawLongBits(ref.nextGaussian()),
                    Double.doubleToRawLongBits(fast.nextGaussian()));
        }
    }
}
