package dev.superchunk.worldgen;

import dev.superchunk.lithium.Long2FloatOpenHashMap;

/**
 * Memoisation cache for {@code ChunkGeneratorEnd.getIslandHeightValue(int, int, int, int)}.
 *
 * <p>That method is a pure function of its four int arguments plus the generator's
 * {@code islandNoise} permutation tables: it reads no mutable state and consumes no random
 * numbers (verified against the 1.12.2 MCP sources). During End terrain generation it is
 * re-evaluated for the same island coordinates from every neighbouring chunk (the 25x25
 * island scan overlaps heavily), so caching is bit-exact and removes most of the repeated
 * {@code NoiseGeneratorSimplex} evaluations.
 *
 * <p>The cache is bounded: once it grows past {@link #MAX_ENTRIES} it is cleared wholesale,
 * which keeps worst-case memory flat during long pre-generation runs.
 */
public final class EndIslandCache {

    public static final int MAX_ENTRIES = 16384;

    // q-superchunk-port-0241 (Lithium collections): the boxed
    // HashMap<Key, Float> is replaced by a primitive open-addressing
    // long->float map. The four int arguments pack losslessly into one
    // long when each fits in a signed 16-bit field; outside that range
    // the cache bypasses itself (get misses, put is a no-op) so an
    // out-of-range coordinate can never alias another island's height.
    private final Long2FloatOpenHashMap cache = new Long2FloatOpenHashMap();

    private static long pack(int islandX, int islandZ, int subX, int subZ) {
        if ((islandX >> 15) != (islandX < 0 ? -1 : 0) || (islandZ >> 15) != (islandZ < 0 ? -1 : 0)
                || (subX >> 15) != (subX < 0 ? -1 : 0) || (subZ >> 15) != (subZ < 0 ? -1 : 0)) {
            return Long.MIN_VALUE;
        }
        return ((long) (islandX & 0xFFFF) << 48) | ((long) (islandZ & 0xFFFF) << 32)
                | ((long) (subX & 0xFFFF) << 16) | (subZ & 0xFFFFL);
    }

    /** Returns the cached height, or {@code null} on a miss. */
    public Float get(int islandX, int islandZ, int subX, int subZ) {
        long key = pack(islandX, islandZ, subX, subZ);
        if (key == Long.MIN_VALUE) {
            return null;
        }
        float value = this.cache.get(key);
        return Float.isNaN(value) ? null : value;
    }

    public void put(int islandX, int islandZ, int subX, int subZ, float value) {
        long key = pack(islandX, islandZ, subX, subZ);
        if (key == Long.MIN_VALUE) {
            return;
        }
        if (this.cache.size() >= MAX_ENTRIES) {
            this.cache.clear();
        }
        this.cache.put(key, value);
    }

    public int size() {
        return this.cache.size();
    }

    public void clear() {
        this.cache.clear();
    }
}
