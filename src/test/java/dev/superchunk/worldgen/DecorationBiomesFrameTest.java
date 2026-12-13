package dev.superchunk.worldgen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Frame-stack semantics of {@link DecorationBiomes} — the contract
 * {@code ChunkDecorationFrameMixin}'s try/finally bracket relies on
 * (pop254 §6 #4): a frame opened for one populate is always closed,
 * including on the throwing path, and nested frames restore in order.
 */
class DecorationBiomesFrameTest {

    @Test
    void beginEndLeavesNoFrame() {
        assertNull(DecorationBiomes.current());
        DecorationBiomes.Frame frame = DecorationBiomes.begin(3, -2);
        assertSame(frame, DecorationBiomes.current());
        assertEquals(3, frame.chunkX);
        assertEquals(-2, frame.chunkZ);
        DecorationBiomes.end();
        assertNull(DecorationBiomes.current());
    }

    @Test
    void nestedFramesRestoreInOrder() {
        DecorationBiomes.Frame outer = DecorationBiomes.begin(0, 0);
        DecorationBiomes.Frame inner = DecorationBiomes.begin(1, 0);
        assertSame(inner, DecorationBiomes.current());
        DecorationBiomes.end();
        assertSame(outer, DecorationBiomes.current());
        DecorationBiomes.end();
        assertNull(DecorationBiomes.current());
    }

    /**
     * The exact shape the mixin wrap uses: when the bracketed call
     * throws, the finally still closes the frame, so a reused pool
     * thread starts its next populate with a clean ThreadLocal instead
     * of the stale frame the old HEAD/RETURN bracket leaked.
     */
    @Test
    void throwingPopulateStillClosesFrame() {
        assertThrows(RuntimeException.class, () -> {
            DecorationBiomes.begin(5, 5);
            try {
                throw new RuntimeException("simulated populate failure");
            } finally {
                DecorationBiomes.end();
            }
        });
        assertNull(DecorationBiomes.current());
    }

    @Test
    void endWithoutFrameIsNoOp() {
        assertNull(DecorationBiomes.current());
        DecorationBiomes.end();
        assertNull(DecorationBiomes.current());
    }
}
