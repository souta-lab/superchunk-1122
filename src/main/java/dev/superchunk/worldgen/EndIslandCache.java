package dev.superchunk.worldgen;

import java.util.HashMap;
import java.util.Map;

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

    private record Key(int islandX, int islandZ, int subX, int subZ) {
    }

    private final Map<Key, Float> cache = new HashMap<>();

    /** Returns the cached height, or {@code null} on a miss. */
    public Float get(int islandX, int islandZ, int subX, int subZ) {
        return this.cache.get(new Key(islandX, islandZ, subX, subZ));
    }

    public void put(int islandX, int islandZ, int subX, int subZ, float value) {
        if (this.cache.size() >= MAX_ENTRIES) {
            this.cache.clear();
        }
        this.cache.put(new Key(islandX, islandZ, subX, subZ), value);
    }

    public int size() {
        return this.cache.size();
    }

    public void clear() {
        this.cache.clear();
    }
}
