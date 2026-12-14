package dev.superchunk.lithium;

import dev.superchunk.lithium.common.world.BiomeTemperatureNoiseCache;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies bit-exactness of {@link BiomeTemperatureNoiseCache} against vanilla
 * {@code Biome.TEMPERATURE_NOISE} evaluation.
 */
class BiomeTemperatureNoiseCacheTest {

    @Test
    void cachedNoiseIsBitExactAcrossCoordinatesAndEdgeCases() {
        BiomeTemperatureNoiseCache.clearCurrentThread();
        NoiseGeneratorPerlin noise = new NoiseGeneratorPerlin(new Random(1234L), 1);

        int[][] edgeCoords = {
                {0, 0},
                {0, Integer.MIN_VALUE},
                {Integer.MIN_VALUE, 0},
                {-1, -1},
                {1024, -1024},
                {123456, -654321}
        };
        for (int[] c : edgeCoords) {
            float expected = BiomeTemperatureNoiseCache.Cache.compute(noise, c[0], c[1]);
            float first = BiomeTemperatureNoiseCache.getNoise(noise, c[0], c[1]);
            float second = BiomeTemperatureNoiseCache.getNoise(noise, c[0], c[1]);
            assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(first),
                    "first lookup mismatch at (" + c[0] + "," + c[1] + ")");
            assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(second),
                    "cached lookup mismatch at (" + c[0] + "," + c[1] + ")");
        }

        // Sweep a 64x64 patch twice to exercise both misses, collisions, and hits
        for (int pass = 0; pass < 2; pass++) {
            for (int x = -32; x < 32; x++) {
                for (int z = -32; z < 32; z++) {
                    float expected = (float) (noise.getValue((double) ((float) x / 8.0F), (double) ((float) z / 8.0F)) * 4.0D);
                    float actual = BiomeTemperatureNoiseCache.getNoise(noise, x, z);
                    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
                }
            }
        }
    }
}
