package dev.superchunk.notickvd.common;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.server.management.PlayerChunkMap;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.StuckLoadSweeper}.
 *
 * <p>Upstream freed loader slots held by loads parked behind a "broken"
 * neighbour in C2ME's chunk-system scheduler
 * ({@code TheChunkSystem.findBrokenBlocker}), failing their futures with
 * {@code ItemHolder.UNLOADED_EXCEPTION}. 1.12.2 has no chunk-system scheduler
 * and no broken-blocker query, so the sweep presently only prunes completed
 * futures; the tracking structure and cadence are kept for the integration
 * stage.
 *
 * <p>Note (1.12.2): broken-blocker detection. When the 1.12.2 load path gains a
 * notion of a permanently-blocked load, re-add: for each tracked future whose
 * position has a broken blocker at its target status, remove it and complete
 * it exceptionally (upstream used the loader-visible unloaded exception; the
 * 1.12.2 loader treats exceptional completion the same way via its
 * thenRunAsync cleanup).
 */
public final class StuckLoadSweeper {

    private static final long INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final int NODE_BUDGET = 64;

    private final Reference2ObjectOpenHashMap<CompletableFuture<Void>, ChunkPos> positions = new Reference2ObjectOpenHashMap<>();
    private long nextSweep = System.nanoTime();

    public CompletableFuture<Void> track(CompletableFuture<Void> future, ChunkPos pos) {
        this.positions.put(future, pos);
        return future;
    }

    /** Call just before the loader prunes its done futures. */
    public void sweep(PlayerChunkMap playerChunkMap) {
        this.positions.keySet().removeIf(CompletableFuture::isDone);
        if (this.positions.isEmpty()) {
            return;
        }
        final long now = System.nanoTime();
        if (now - this.nextSweep < 0L) {
            return;
        }
        this.nextSweep = now + INTERVAL_NANOS;
        // Note (1.12.2): broken-blocker scan (see class Javadoc). Upstream shape:
        //   ReferenceArrayList<CompletableFuture<Void>> stuck = null;
        //   for (entry : this.positions.reference2ObjectEntrySet()) {
        //       if (system.findBrokenBlocker(entry.getValue(), SERVER_ACCESSIBLE, NODE_BUDGET) != null) {
        //           if (stuck == null) stuck = new ReferenceArrayList<>();
        //           stuck.add(entry.getKey());
        //       }
        //   }
        // No 1.12.2 counterpart query exists yet, so nothing is failed here.
        ReferenceArrayList<CompletableFuture<Void>> stuck = null;
        if (stuck != null) {
            for (CompletableFuture<Void> future : stuck) {
                this.positions.remove(future);
                future.completeExceptionally(new IllegalStateException("chunk load unloaded"));
            }
        }
    }
}
