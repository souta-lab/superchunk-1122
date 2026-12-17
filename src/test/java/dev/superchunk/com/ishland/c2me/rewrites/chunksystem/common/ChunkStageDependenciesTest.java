package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import dev.superchunk.com.ishland.flowsched.scheduler.KeyStatusPair;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.Chunk;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-superchunk-port-0328: the POPULATED gate must be the vanilla-exact
 * precondition for decoration — east / south / south-east at
 * ACCESSIBLE — not the full 3x3 neighbourhood an earlier shape of the
 * port demanded. The 3x3 gate, combined with gate-only dependencies,
 * deadlocked the outer ring of every bounded demand area (the 25x25
 * spawn grid stalled at 529/625 populated).
 */
public class ChunkStageDependenciesTest {

    @Test
    void populatedGateIsEastSouthSouthEastAtAccessible() {
        int x = 5;
        int z = -7;
        KeyStatusPair<Long, Chunk, ChunkSystem>[] deps =
                ChunkStage.populateDependencies(ChunkPos.asLong(x, z));
        assertEquals(3, deps.length);
        Set<Long> keys = new HashSet<>();
        for (KeyStatusPair<Long, Chunk, ChunkSystem> dep : deps) {
            keys.add(dep.key());
            assertEquals(ChunkStage.ACCESSIBLE, dep.status());
        }
        assertEquals(Set.of(
                ChunkPos.asLong(x + 1, z),
                ChunkPos.asLong(x, z + 1),
                ChunkPos.asLong(x + 1, z + 1)), keys);
    }

    @Test
    void populatedGateNeverIncludesSelfOrWestNorthNeighbours() {
        long key = ChunkPos.asLong(0, 0);
        for (KeyStatusPair<Long, Chunk, ChunkSystem> dep : ChunkStage.populateDependencies(key)) {
            int dx = (int) dep.key().longValue();
            int dz = (int) (dep.key().longValue() >> 32);
            assertTrue(dx >= 0 && dz >= 0 && (dx + dz) > 0,
                    "dependency must be east/south of the chunk, got (" + dx + "," + dz + ")");
        }
    }

    @Test
    void baseAndAccessibleHaveNoDependencies() {
        // Both implementations ignore the holder and return the shared
        // empty array, so a null holder is safe here.
        assertEquals(0, ChunkStage.BASE.getDependencies(null).length);
        assertEquals(0, ChunkStage.ACCESSIBLE.getDependencies(null).length);
    }
}
