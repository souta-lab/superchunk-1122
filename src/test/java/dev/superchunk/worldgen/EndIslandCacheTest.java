package dev.superchunk.worldgen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EndIslandCacheTest {

    @Test
    void missReturnsNullAndPutRoundTrips() {
        EndIslandCache cache = new EndIslandCache();
        assertNull(cache.get(3, -7, 1, 1));
        cache.put(3, -7, 1, 1, 42.5f);
        assertEquals(42.5f, cache.get(3, -7, 1, 1));
        assertNull(cache.get(3, -7, 1, 2), "sub coordinates are part of the key");
    }

    @Test
    void cacheIsBounded() {
        EndIslandCache cache = new EndIslandCache();
        for (int i = 0; i < EndIslandCache.MAX_ENTRIES + 10; ++i) {
            cache.put(i, i, 1, 1, (float) i);
        }
        assertEquals(true, cache.size() <= EndIslandCache.MAX_ENTRIES);
    }
}
