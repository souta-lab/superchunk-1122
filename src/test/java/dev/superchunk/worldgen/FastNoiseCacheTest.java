package dev.superchunk.worldgen;

import net.minecraft.world.gen.NoiseGeneratorOctaves;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class FastNoiseCacheTest {

    @Test
    void cachesCapturePerInstanceAndStaysBitExact() {
        FastNoiseCache.clear();
        NoiseGeneratorOctaves vanilla = new NoiseGeneratorOctaves(new Random(987654321L), 16);
        FastNoiseOctaves first = FastNoiseCache.get(vanilla);
        assertNotNull(first);
        assertSame(first, FastNoiseCache.get(vanilla), "second lookup must hit the cache");

        double[] expected = vanilla.generateNoiseOctaves(null, -32, 0, 4096, 5, 33, 5,
                684.412, 684.412, 684.412);
        double[] actual = first.generateNoiseOctaves(null, -32, 0, 4096, 5, 33, 5,
                684.412, 684.412, 684.412);
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]),
                    Double.doubleToRawLongBits(actual[i]), "bit mismatch at " + i);
        }
    }

    @Test
    void nullSourceIsIneligible() {
        assertNull(FastNoiseCache.get(null));
    }
}
