package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0331: the genuine-demand signal for promoting a
 * dependency-only registration (whose populate cascade was suppressed
 * at registration, q-0328) is player presence within view distance —
 * the Chebyshev test at the heart of
 * {@code ChunkSystem.promoteSuppressedNearPlayers}. The boundary is
 * inclusive, matching vanilla's player chunk map: a chunk exactly at
 * view distance is watched and provided.
 */
public class GenuineDemandPromotionTest {

    @Test
    void chunkAtPlayerPositionIsDemanded() {
        assertTrue(ChunkSystem.withinViewDistance(5, -7, 5, -7, 10));
    }

    @Test
    void chunkExactlyAtViewDistanceIsDemanded() {
        assertTrue(ChunkSystem.withinViewDistance(0, 0, 10, 3, 10));
        assertTrue(ChunkSystem.withinViewDistance(0, 0, -4, -10, 10));
    }

    @Test
    void chunkBeyondViewDistanceOnEitherAxisIsNotDemanded() {
        assertFalse(ChunkSystem.withinViewDistance(0, 0, 11, 0, 10));
        assertFalse(ChunkSystem.withinViewDistance(0, 0, 0, -11, 10));
    }

    @Test
    void chebyshevNotEuclideanDiagonalCountsOnce() {
        // A diagonal chunk at (10, 10) is at Chebyshev distance 10:
        // watched, even though its Euclidean distance exceeds 10.
        assertTrue(ChunkSystem.withinViewDistance(0, 0, 10, 10, 10));
        assertFalse(ChunkSystem.withinViewDistance(0, 0, 11, 11, 10));
    }
}
