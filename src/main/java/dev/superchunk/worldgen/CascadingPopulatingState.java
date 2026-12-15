package dev.superchunk.worldgen;

import net.minecraft.util.math.ChunkPos;

/**
 * Per-thread storage backing Forge's {@code Chunk.populating} field
 * (q-superchunk-port-0313).
 *
 * <p>Forge 1.12.2 stores {@code Chunk.populating} in a single {@code static}
 * field, assuming chunk population only ever runs on the server thread.
 * When SuperChunk's {@code ChunkSystem} runs {@code chunk.populate()} in
 * parallel across worker threads, worker B observes worker A's non-null
 * {@code Chunk.populating} and emits thousands of false-positive
 * {@code causing cascading worldgen lag} WARN messages per run.
 *
 * <p>Redirecting reads/writes of {@code Chunk.populating} to this
 * {@link ThreadLocal} eliminates cross-thread false positives while
 * preserving Forge's genuine same-thread cascading worldgen detection.
 */
public final class CascadingPopulatingState {

    private static final ThreadLocal<ChunkPos> POPULATING = new ThreadLocal<>();

    private CascadingPopulatingState() {
    }

    public static ChunkPos get() {
        return POPULATING.get();
    }

    public static void set(ChunkPos pos) {
        if (pos == null) {
            POPULATING.remove();
        } else {
            POPULATING.set(pos);
        }
    }

    public static void clear() {
        POPULATING.remove();
    }
}
