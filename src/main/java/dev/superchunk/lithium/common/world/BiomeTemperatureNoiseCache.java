package dev.superchunk.lithium.common.world;

import net.minecraft.world.gen.NoiseGeneratorPerlin;

import java.util.Arrays;

/**
 * Thread-local 1024-entry direct-mapped cache for {@code Biome.TEMPERATURE_NOISE}
 * evaluations keyed by {@code (x, z)}. Because {@code Biome.TEMPERATURE_NOISE} is a
 * static immutable Perlin noise generator, the cached float is bit-identical to
 * {@code (float) (noise.getValue((double) ((float) x / 8.0F), (double) ((float) z / 8.0F)) * 4.0D)}.
 */
public final class BiomeTemperatureNoiseCache {

    private static final int CAPACITY = 1024;
    private static final int MASK = CAPACITY - 1;
    private static final long EMPTY_KEY = Long.MIN_VALUE;

    private static final ThreadLocal<Cache> THREAD_CACHE = ThreadLocal.withInitial(Cache::new);

    private BiomeTemperatureNoiseCache() {
    }

    public static float getNoise(NoiseGeneratorPerlin noise, int x, int z) {
        return THREAD_CACHE.get().get(noise, x, z);
    }

    public static void clearCurrentThread() {
        THREAD_CACHE.get().clear();
    }

    public static final class Cache {
        private final long[] keys = new long[CAPACITY];
        private final float[] values = new float[CAPACITY];

        Cache() {
            Arrays.fill(this.keys, EMPTY_KEY);
        }

        public void clear() {
            Arrays.fill(this.keys, EMPTY_KEY);
        }

        public float get(NoiseGeneratorPerlin noise, int x, int z) {
            long key = (((long) x) & 0xFFFFFFFFL) | (((long) z) << 32);
            if (key == EMPTY_KEY) {
                return compute(noise, x, z);
            }
            int idx = mixIndex(x, z);
            if (this.keys[idx] == key) {
                return this.values[idx];
            }
            float val = compute(noise, x, z);
            this.keys[idx] = key;
            this.values[idx] = val;
            return val;
        }

        private static int mixIndex(int x, int z) {
            int h = x * 0x9E3779B9 ^ z * 0x85EBCA6B;
            h ^= (h >>> 16);
            return h & MASK;
        }

        public static float compute(NoiseGeneratorPerlin noise, int x, int z) {
            return (float) (noise.getValue((double) ((float) x / 8.0F), (double) ((float) z / 8.0F)) * 4.0D);
        }
    }
}
