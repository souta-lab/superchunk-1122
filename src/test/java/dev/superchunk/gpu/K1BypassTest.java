package dev.superchunk.gpu;

import dev.superchunk.SuperChunkDiag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** q-superchunk-port-0073: K=1 GPU bypass decision + diag gate default. */
class K1BypassTest {

    @Test
    void bypassBelowEfficientBatchSize() {
        assertTrue(OverworldGpuTerrain.shouldBypassK1(0));
        assertTrue(OverworldGpuTerrain.shouldBypassK1(1));
        assertFalse(OverworldGpuTerrain.shouldBypassK1(
                GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS));
        // q-0237 recalibration: MIN_EFFICIENT is now 128 (VK-measured), so a
        // mid-size batch like 32 must bypass to CPU, not dispatch to GPU.
        assertTrue(OverworldGpuTerrain.shouldBypassK1(32));
    }

    @Test
    void genLockFlagIsThreadLocalAndClearable() {
        assertFalse(OverworldGpuTerrain.genLockHeld());
        OverworldGpuTerrain.setGenLockHeld(true);
        assertTrue(OverworldGpuTerrain.genLockHeld());
        OverworldGpuTerrain.setGenLockHeld(false);
        assertFalse(OverworldGpuTerrain.genLockHeld());
    }

    @Test
    void diagOffByDefault() {
        // Legs opt in with -Dsuperchunk.diag=true; unit runs must not set it.
        assertFalse(SuperChunkDiag.ENABLED);
    }
}
