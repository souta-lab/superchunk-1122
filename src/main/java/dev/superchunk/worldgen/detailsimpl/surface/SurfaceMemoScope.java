package dev.superchunk.worldgen.detailsimpl.surface;

import net.minecraft.world.chunk.ChunkPrimer;

/**
 * Thread-local activation scope for the surface column memo
 * ({@code MixinSurfaceColumnMemo}).
 *
 * <p>The memo hooks {@code ChunkPrimer.getBlockState} / {@code setBlockState} themselves,
 * so it must only engage while a caller that provably routes every primer write through
 * {@code setBlockState} is running: in 1.12.2 that is
 * {@code ChunkGeneratorOverworld.replaceBiomeBlocks} (the per-column
 * {@code Biome.genTerrainBlocks} surface pass). The scope is armed with the exact primer
 * instance for the duration of that call; the memo consults {@link #activeFor} on every
 * hooked call, so reads/writes on any other primer, or outside the call, are untouched.
 * A depth counter keeps arm/disarm balanced under (unexpected) nesting.
 */
public final class SurfaceMemoScope {

    private static final ThreadLocal<ChunkPrimer> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    private static final ThreadLocal<int[]> DIRECT_WRITE_GEN = ThreadLocal.withInitial(() -> new int[1]);

    private SurfaceMemoScope() {
    }

    public static void arm(ChunkPrimer primer) {
        int[] depth = DEPTH.get();
        if (depth[0] == 0) {
            ACTIVE.set(primer);
        }
        depth[0]++;
    }

    public static void disarm(ChunkPrimer primer) {
        int[] depth = DEPTH.get();
        if (depth[0] > 0) {
            depth[0]--;
        }
        if (depth[0] == 0 && ACTIVE.get() == primer) {
            ACTIVE.remove();
        }
    }

    public static boolean activeFor(ChunkPrimer primer) {
        return primer != null && ACTIVE.get() == primer;
    }

    /**
     * Signals that a direct-primer fast path (such as {@code SurfaceGradientFast}) wrote
     * directly to {@code ChunkPrimer.data} on the current thread, invalidating any cached
     * column entries held by {@code MixinSurfaceColumnMemo}.
     */
    public static void notifyDirectWrite() {
        DIRECT_WRITE_GEN.get()[0]++;
    }

    public static int directWriteGen() {
        return DIRECT_WRITE_GEN.get()[0];
    }
}
