package dev.superchunk.worldgen;

import java.util.ArrayList;
import java.util.List;

/**
 * Thread-local replacement for the vanilla {@code net.minecraft.world.gen.layer.IntCache}.
 *
 * <p>Vanilla {@code IntCache} keeps its free/in-use array pools in {@code static} lists guarded by
 * a single {@code synchronized} monitor. That makes the whole {@code GenLayer} biome pipeline
 * effectively serial and is the hard blocker for parallel Phase 1 (terrain) generation in 1.12.2.
 * This class mirrors the vanilla allocation semantics exactly (same size classes, same
 * reuse order, same {@code resetIntCache} behaviour of dropping one free array per class),
 * but every thread owns an independent pool, so no locking is needed on the hot path.
 *
 * <p>Semantics copied 1:1 from the 1.12.2 MCP sources of {@code IntCache}:
 * sizes {@code <= 256} use the small pool (256-int arrays); larger sizes use the large pool,
 * whose array length grows monotonically to the largest requested size (clearing both large
 * lists when it grows).
 */
public final class ThreadLocalIntCache {

    private static final class State {
        int intCacheSize = 256;
        final List<int[]> freeSmallArrays = new ArrayList<>();
        final List<int[]> inUseSmallArrays = new ArrayList<>();
        final List<int[]> freeLargeArrays = new ArrayList<>();
        final List<int[]> inUseLargeArrays = new ArrayList<>();
    }

    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

    private ThreadLocalIntCache() {
    }

    public static int[] getIntCache(int size) {
        State state = STATE.get();
        if (size <= 256) {
            if (state.freeSmallArrays.isEmpty()) {
                int[] aint = new int[256];
                state.inUseSmallArrays.add(aint);
                return aint;
            } else {
                int[] aint = state.freeSmallArrays.remove(state.freeSmallArrays.size() - 1);
                state.inUseSmallArrays.add(aint);
                return aint;
            }
        } else if (size > state.intCacheSize) {
            state.intCacheSize = size;
            state.freeLargeArrays.clear();
            state.inUseLargeArrays.clear();
            int[] aint = new int[state.intCacheSize];
            state.inUseLargeArrays.add(aint);
            return aint;
        } else if (state.freeLargeArrays.isEmpty()) {
            int[] aint = new int[state.intCacheSize];
            state.inUseLargeArrays.add(aint);
            return aint;
        } else {
            int[] aint = state.freeLargeArrays.remove(state.freeLargeArrays.size() - 1);
            state.inUseLargeArrays.add(aint);
            return aint;
        }
    }

    /** Mirrors vanilla {@code IntCache.resetIntCache()} for the calling thread's pool only. */
    public static void resetIntCache() {
        State state = STATE.get();
        if (!state.freeLargeArrays.isEmpty()) {
            state.freeLargeArrays.remove(state.freeLargeArrays.size() - 1);
        }
        if (!state.freeSmallArrays.isEmpty()) {
            state.freeSmallArrays.remove(state.freeSmallArrays.size() - 1);
        }
        state.freeLargeArrays.addAll(state.inUseLargeArrays);
        state.freeSmallArrays.addAll(state.inUseSmallArrays);
        state.inUseLargeArrays.clear();
        state.inUseSmallArrays.clear();
    }

    /** Cache-size string for the calling thread's pool, in the vanilla format. */
    public static String getCacheSizes() {
        State state = STATE.get();
        return "cache: " + state.freeLargeArrays.size()
                + ", tcache: " + state.freeSmallArrays.size()
                + ", allocated: " + state.inUseLargeArrays.size()
                + ", tallocated: " + state.inUseSmallArrays.size();
    }

    /** Drops the calling thread's pool entirely (used by tests and worker shutdown). */
    public static void clearThreadState() {
        STATE.remove();
    }
}
