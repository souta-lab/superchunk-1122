package dev.superchunk.scheduler;

/**
 * Single-anchor populate confinement (q-superchunk-port-0449, Phase 1A).
 *
 * <p>Vanilla decoration of a chunk writes forward from that chunk: the
 * features seeded by {@code ChunkGenerator.populate(x, z)} place blocks
 * in the 2x2 chunk block anchored at the populated chunk itself —
 * offsets (0..1, 0..1), never in the -x/-z direction. The
 * <i>single-anchor discipline</i> makes that shape an explicit,
 * checkable contract: while a populate task runs, the calling thread
 * carries the anchor chunk in this {@link ThreadLocal}, and any write
 * whose target chunk falls outside
 * {@link ColorWaveScheduler#withinAnchor} is by definition outside the
 * discipline.
 *
 * <p>This is the missing precondition for {@link ColorWaveScheduler.Mode#FOUR}:
 * same-colour FOUR chunks are only 2 apart, which is safe exactly when
 * every populate write is confined to its anchor's 2x2 block (two
 * same-colour anchor blocks {@code [x, x+1]} and {@code [x+2, x+3]}
 * never overlap). FOUR stays unused until a bit-exact gate passes for
 * it; the production wave mode is {@link ColorWaveScheduler.Mode#NINE},
 * whose 3x3 margin is safe for unconfined legacy populate.
 *
 * <p>Anchors nest (a populate cascade can re-enter populate for a
 * neighbour on the same thread), so {@link #push} returns the previous
 * anchor and {@link #pop} restores it — the same save/restore shape as
 * {@code CascadingPopulatingState}. Minecraft-free: coordinates only.
 */
public final class PopulateAnchor {

    private static final ThreadLocal<int[]> CURRENT = new ThreadLocal<>();

    private PopulateAnchor() {
    }

    /**
     * Installs {@code (x, z)} as this thread's populate anchor and
     * returns the previous anchor (or {@code null}); pass the returned
     * value to {@link #pop} when the populate run ends.
     */
    public static int[] push(int x, int z) {
        int[] previous = CURRENT.get();
        CURRENT.set(new int[]{x, z});
        return previous;
    }

    /** Restores the anchor saved by {@link #push} ({@code null} clears). */
    public static void pop(int[] previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    /** True while this thread is running an anchor-confined populate. */
    public static boolean isActive() {
        return CURRENT.get() != null;
    }

    /** Anchor chunk x, or {@code null} when no populate is running here. */
    public static Integer anchorX() {
        int[] anchor = CURRENT.get();
        return anchor == null ? null : anchor[0];
    }

    /** Anchor chunk z, or {@code null} when no populate is running here. */
    public static Integer anchorZ() {
        int[] anchor = CURRENT.get();
        return anchor == null ? null : anchor[1];
    }

    /**
     * Confinement check: true when a write into chunk {@code (wx, wz)}
     * is inside this thread's current anchor block. With no active
     * anchor there is nothing to confine against and the check passes
     * (the caller is not running under the discipline).
     */
    public static boolean confines(int wx, int wz) {
        int[] anchor = CURRENT.get();
        return anchor == null || ColorWaveScheduler.withinAnchor(anchor[0], anchor[1], wx, wz);
    }
}
