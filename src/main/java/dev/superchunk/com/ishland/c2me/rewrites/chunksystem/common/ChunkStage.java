package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import dev.superchunk.com.ishland.flowsched.scheduler.ItemHolder;
import dev.superchunk.com.ishland.flowsched.scheduler.ItemStatus;
import dev.superchunk.com.ishland.flowsched.scheduler.KeyStatusPair;
import net.minecraft.world.chunk.Chunk;

import java.util.concurrent.CompletableFuture;

/**
 * The 1.12.2 translation of C2ME's chunk status progression
 * ({@code com.ishland.c2me.rewrites.chunksystem.common.ChunkStatus} /
 * {@code TheChunkSystem} upstream).
 *
 * <p>Upstream drives the 1.21 {@code ChunkStatus} ladder
 * (EMPTY &rarr; STRUCTURE_STARTS &rarr; &hellip; &rarr; FULL) through
 * {@code ChunkHolder} / {@code ChunkMap}. None of those types exist in
 * 1.12.2; the lifecycle here is {@code ChunkProviderServer.provideChunk}
 * / {@code loadChunk} plus {@code PlayerChunkMap}. The port therefore
 * maps the upstream <em>meaning</em> — status-gated, dependency-ordered,
 * parallel chunk work — onto the four states a 1.12.2 chunk actually
 * passes through:
 *
 * <ul>
 *   <li>{@link #EMPTY} — nothing is known about the position.</li>
 *   <li>{@link #BASE} — the chunk object exists (read from disk or
 *       generated) but is <b>not</b> registered in {@code loadedChunks}
 *       and {@code onLoad} has not run. Pure data work; runs on
 *       scheduler workers. This is the stage that pipelines disk loads
 *       and terrain generation ahead of demand.</li>
 *   <li>{@link #ACCESSIBLE} — registered in {@code loadedChunks} and
 *       {@code onLoad} has run, so game code may observe the chunk.
 *       This is the status {@code provideChunk} demands: vanilla's
 *       contract returns the chunk at exactly this point (its own
 *       decoration is triggered by the neighbourhood cascade, not
 *       guaranteed for the returned chunk). Registration touches world
 *       state and fires {@code ChunkEvent.Load}, so this stage is
 *       main-thread only.</li>
 *   <li>{@link #POPULATED} — the vanilla cascade
 *       ({@code Chunk.populate(provider, generator)}) has run for this
 *       chunk. Depends on the east / south / south-east neighbours
 *       being at least {@link #ACCESSIBLE}: exactly the set vanilla's
 *       own cascade requires loaded before it decorates a chunk
 *       (Chunk.populate reads (x+1,z), (x,z+1) and (x+1,z+1) through
 *       {@code getLoadedChunk}; the remaining neighbours are decorated
 *       by their own cascades, opportunistically). An earlier shape of
 *       this port demanded the full 3&times;3 neighbourhood here, which
 *       is stricter than vanilla and — combined with gate-only
 *       dependencies — deadlocked the outer ring of any bounded demand
 *       area (the 25&times;25 spawn grid stalled at 529/625 populated).
 *       Runs on scheduler workers under the per-generator lock, so
 *       decoration overlaps the server thread instead of serialising
 *       inside {@code provideChunk}.</li>
 * </ul>
 *
 * <p>Statuses above {@code ACCESSIBLE} that upstream separates
 * (lighting, ticking / {@code ensureTickingStatus}) have no 1.12.2
 * counterpart — lighting is Pulsar's domain in this stack and 1.12.2
 * has no ticking-level separation — so they are not modelled; see the
 * audit reclassification for the per-unit accounting.
 */
public enum ChunkStage implements ItemStatus<Long, Chunk, ChunkSystem> {

    EMPTY {
        @Override
        public CompletableFuture<Void> upgradeToThis(ChunkSystem context, ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("EMPTY is the initial status and is never upgraded to"));
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyStatusPair<Long, Chunk, ChunkSystem>[] getDependencies(ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return EMPTY_DEPENDENCIES;
        }
    },

    BASE {
        @Override
        public CompletableFuture<Void> upgradeToThis(ChunkSystem context, ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return context.materialize(holder);
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyStatusPair<Long, Chunk, ChunkSystem>[] getDependencies(ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return EMPTY_DEPENDENCIES;
        }
    },

    ACCESSIBLE {
        @Override
        public CompletableFuture<Void> upgradeToThis(ChunkSystem context, ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return context.register(holder);
        }

        @Override
        public boolean requiresMainThread() {
            return true;
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyStatusPair<Long, Chunk, ChunkSystem>[] getDependencies(ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return EMPTY_DEPENDENCIES;
        }
    },

    POPULATED {
        @Override
        public CompletableFuture<Void> upgradeToThis(ChunkSystem context, ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return context.runPopulate(holder);
        }

        @Override
        public boolean isDispatchReady(ChunkSystem context, ItemHolder<Long, Chunk, ChunkSystem> holder) {
            // Populate start order as a dispatch-time gate
            // (q-superchunk-port-0603): replaces the spin-and-help
            // start gate that used to run inside runPopulate, whose
            // POPULATE_ORDER_HELPING bypass let helped populates skip
            // the order entirely (seat-2 audit qp-sc0602-0639 route 1).
            return context.isPopulateOrderReady(holder.getKey());
        }

        @Override
        public KeyStatusPair<Long, Chunk, ChunkSystem>[] getDependencies(ItemHolder<Long, Chunk, ChunkSystem> holder) {
            return populateDependencies(holder.getKey());
        }
    };

    /**
     * The POPULATED gate for the chunk at {@code key}: vanilla-exact
     * precondition for decorating it — the chunks its features can
     * write into (east, south, south-east) at {@link #ACCESSIBLE}.
     * Extracted as a static so the shape is unit-testable without a
     * scheduler holder.
     */
    @SuppressWarnings("unchecked")
    static KeyStatusPair<Long, Chunk, ChunkSystem>[] populateDependencies(long key) {
        int x = (int) key;
        int z = (int) (key >> 32);
        KeyStatusPair<Long, Chunk, ChunkSystem>[] deps = new KeyStatusPair[3];
        deps[0] = new KeyStatusPair<>(net.minecraft.util.math.ChunkPos.asLong(x + 1, z), ACCESSIBLE);
        deps[1] = new KeyStatusPair<>(net.minecraft.util.math.ChunkPos.asLong(x, z + 1), ACCESSIBLE);
        deps[2] = new KeyStatusPair<>(net.minecraft.util.math.ChunkPos.asLong(x + 1, z + 1), ACCESSIBLE);
        return deps;
    }

    @Override
    @SuppressWarnings("unchecked")
    public ItemStatus<Long, Chunk, ChunkSystem>[] getAllStatuses() {
        return (ItemStatus<Long, Chunk, ChunkSystem>[]) (ItemStatus<?, ?, ?>[]) values();
    }
}
