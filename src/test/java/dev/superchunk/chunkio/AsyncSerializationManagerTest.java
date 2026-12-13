package dev.superchunk.chunkio;

import net.minecraft.util.math.ChunkPos;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class AsyncSerializationManagerTest {

    @Test
    void stripeIsStablePerRegionFileAndDiffersAcrossRegions() {
        File dir = new File("/tmp/world/DIM0/region");
        long a = AsyncSerializationManager.regionStripe(dir, new ChunkPos(0, 0));
        long b = AsyncSerializationManager.regionStripe(dir, new ChunkPos(31, 31));
        long c = AsyncSerializationManager.regionStripe(dir, new ChunkPos(32, 0));
        assertEquals(a, b, "chunks in one region file share a stripe (serial writes)");
        assertNotEquals(a, c, "different region files get different stripes (parallel writes)");
        File otherDir = new File("/tmp/world/DIM-1/region");
        assertNotEquals(a, AsyncSerializationManager.regionStripe(otherDir, new ChunkPos(0, 0)),
                "different save directories get different stripes");
    }
}
