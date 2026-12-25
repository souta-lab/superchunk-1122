package dev.superchunk.server;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Layer 1 of the K2 fix (q-superchunk-port-0512; design qp-sc0510-1032
 * section 3.1): deferred chunk activation.
 *
 * <p>Vanilla {@code Chunk.onLoad()} joins entities, adds tile entities
 * and posts {@code ChunkEvent.Load} on whatever thread calls it. Two
 * SuperChunk call sites can reach it off the server thread: the
 * ChunkSystem dormant-revival branch (Site A) and the prefetch
 * consumption branch of {@code ChunkProviderServerMixin} (Site C).
 * Off-thread, {@code onLoad} -&gt; {@code WorldServer.loadEntities} -&gt;
 * the duplicate-UUID branch of {@code canAddEntity} can run
 * {@code World.removeEntityDangerously}, mutating the plain
 * {@code ArrayList loadedEntityList} concurrently with the server
 * thread (the K2 race). Layer 2 ({@link PendingEntityLoads}) confines
 * only the entity join; this queue confines the whole activation.
 *
 * <p>One queue per {@code WorldServer}, held in a static weak registry
 * (design open point O3): both offer sites (ChunkSystem and the
 * provider mixin) resolve the same per-world instance through
 * {@link #forWorld(WorldServer)}, and the drain mixin
 * ({@code ChunkActivationDeferMixin}) drains it at the head of
 * {@code WorldServer.tick}. Entries are deduplicated by
 * {@code ChunkPos.asLong} for as long as an activation is pending, so
 * {@code onLoad} runs exactly once per chunk lifecycle. At drain time
 * an entry whose chunk is no longer the provider's loaded chunk at
 * its position is dropped and counted ({@code droppedUnloaded}),
 * mirroring {@link PendingEntityLoads}.
 */
public final class PendingChunkActivations {

    private static final java.util.Map<WorldServer, PendingChunkActivations> BY_WORLD =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static PendingChunkActivations forWorld(WorldServer world) {
        synchronized (BY_WORLD) {
            return BY_WORLD.computeIfAbsent(world, w -> new PendingChunkActivations());
        }
    }

    /** Existing queue or null — the tick drain must not create one for worlds that never defer. */
    public static PendingChunkActivations peek(WorldServer world) {
        synchronized (BY_WORLD) {
            return BY_WORLD.get(world);
        }
    }

    private record Entry(Chunk chunk, boolean runPopulate, ChunkProviderServer provider,
                         IChunkGenerator generator, ChunkSystem system, long queuedAtNanos) {
    }

    private final ConcurrentLinkedQueue<Entry> queue = new ConcurrentLinkedQueue<>();
    private final Set<Long> pendingKeys = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean draining = new AtomicBoolean();

    public final AtomicLong deferred = new AtomicLong();
    public final AtomicLong deduped = new AtomicLong();
    public final AtomicLong drained = new AtomicLong();
    public final AtomicLong droppedUnloaded = new AtomicLong();

    /**
     * Enqueues a deferred activation for {@code chunk}. Returns false
     * (and counts {@code deduped}) when an activation for the same
     * position is already pending.
     *
     * @param system the owning ChunkSystem for Site A entries (its
     *               POPULATED stage adopt runs after populate at drain
     *               time), or null for Site C entries, which need no
     *               scheduler adopt.
     */
    public boolean offer(Chunk chunk, boolean runPopulate, ChunkProviderServer provider,
                         IChunkGenerator generator, ChunkSystem system) {
        long key = ChunkPos.asLong(chunk.x, chunk.z);
        if (!this.pendingKeys.add(key)) {
            this.deduped.incrementAndGet();
            return false;
        }
        this.queue.offer(new Entry(chunk, runPopulate, provider, generator, system, System.nanoTime()));
        this.deferred.incrementAndGet();
        return true;
    }

    public boolean isEmpty() {
        return this.queue.isEmpty();
    }

    /**
     * Drains pending activations on the server thread, in vanilla
     * order per entry: {@code onLoad()} first, then {@code populate()}
     * when requested and the chunk is not yet terrain-populated.
     * Re-entrant calls (an {@code onLoad} cascade reaching the tick
     * drain again) are no-ops; the outer drain picks up any entries
     * offered meanwhile.
     */
    public void drain(WorldServer world) {
        if (!this.draining.compareAndSet(false, true)) {
            return;
        }
        try {
            Entry entry;
            while ((entry = this.queue.poll()) != null) {
                long key = ChunkPos.asLong(entry.chunk().x, entry.chunk().z);
                this.pendingKeys.remove(key);
                Chunk loaded = entry.provider().getLoadedChunk(entry.chunk().x, entry.chunk().z);
                if (loaded != entry.chunk()) {
                    this.droppedUnloaded.incrementAndGet();
                    continue;
                }
                // Positive control (q-superchunk-port-0553): a deferred
                // activation's onLoad is counted here, under its origin
                // route — Site A entries carry their ChunkSystem, Site C
                // entries carry null (see offer()).
                SuperChunkDiag.recordK2OnLoad(
                        entry.system() != null ? SuperChunkDiag.ONLOAD_DORMANT : SuperChunkDiag.ONLOAD_SITEC,
                        SuperChunkDiag.onServerThread(world));
                entry.chunk().onLoad();
                if (entry.runPopulate() && !entry.chunk().isTerrainPopulated()) {
                    entry.chunk().populate(entry.provider(), entry.generator());
                }
                if (entry.system() != null && entry.chunk().isTerrainPopulated()) {
                    entry.system().adoptPopulatedFromActivation(key, entry.chunk());
                }
                this.drained.incrementAndGet();
            }
        } finally {
            this.draining.set(false);
        }
    }
}
