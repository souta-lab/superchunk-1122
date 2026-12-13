package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.WeakHashMap;
import java.util.Map;

/**
 * Registry of live {@link ChunkSystem} instances (one per eligible
 * {@code ChunkProviderServer}). Exists outside the mixin class on
 * purpose: mixin statics are merged into the target class, so code
 * outside the mixin (the {@code /sc} command) cannot reach them through
 * the mixin class name — it would see a separate, empty copy.
 */
public final class ChunkSystems {

    private static final Map<ChunkSystem, Boolean> INSTANCES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ChunkSystems() {
    }

    public static void register(ChunkSystem system) {
        INSTANCES.put(system, Boolean.TRUE);
    }

    /** Snapshot of all live chunk systems. */
    public static List<ChunkSystem> all() {
        synchronized (INSTANCES) {
            return new ArrayList<>(INSTANCES.keySet());
        }
    }

    /** Total pending (busy) holders across all live systems. */
    public static int totalPending() {
        int total = 0;
        for (ChunkSystem system : all()) {
            total += system.pendingCount();
        }
        return total;
    }
}
