package dev.superchunk.server;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-thread confinement queue for {@code WorldServer.loadEntities}
 * (K2 fix step 2, q-superchunk-port-0513; design qp-sc0510-1032 section
 * 3.3, modelled on the spawn-defer queue shape).
 *
 * <p>Vanilla {@code Chunk.onLoad()} joins a chunk's entities through
 * {@code WorldServer.loadEntities}; when that runs on a worldgen worker
 * thread, the duplicate-UUID branch of {@code canAddEntity} can call
 * {@code World.removeEntityDangerously}, which mutates the plain
 * {@code ArrayList loadedEntityList} concurrently with the server
 * thread's {@code updateEntities} (the K2 race). This queue defers the
 * whole collection to the server thread, where the same vanilla code
 * runs serially one tick later.
 *
 * <p>One instance per {@code WorldServer} (held by
 * {@code EntityLoadDeferMixin}). Entities are deduplicated by UUID for
 * as long as their entry is pending, so a double {@code onLoad} cannot
 * double-join. At drain time, entities whose chunk is no longer loaded
 * are dropped and counted, mirroring the spawn queue's dropped
 * semantics.
 */
public final class PendingEntityLoads {

    private final ConcurrentLinkedQueue<List<Entity>> queue = new ConcurrentLinkedQueue<>();
    private final Set<UUID> pendingUuids = ConcurrentHashMap.newKeySet();

    public final AtomicLong deferred = new AtomicLong();
    public final AtomicLong deduped = new AtomicLong();
    public final AtomicLong drained = new AtomicLong();
    public final AtomicLong droppedUnloaded = new AtomicLong();

    /** Snapshots and enqueues a collection; returns the number accepted. */
    public int offer(Collection<Entity> entities) {
        List<Entity> accepted = new ArrayList<>(entities.size());
        for (Entity entity : entities) {
            if (entity == null) {
                continue;
            }
            if (this.pendingUuids.add(entity.getUniqueID())) {
                accepted.add(entity);
            } else {
                this.deduped.incrementAndGet();
            }
        }
        if (!accepted.isEmpty()) {
            this.queue.offer(accepted);
            this.deferred.addAndGet(accepted.size());
        }
        return accepted.size();
    }

    public boolean isEmpty() {
        return this.queue.isEmpty();
    }

    /**
     * Drains pending collections on the server thread. Must be called
     * with the owning mixin's drain flag set (or on the server thread,
     * which the {@code loadEntities} HEAD inject also accepts) so the
     * re-entrant {@code loadEntities} calls are not deferred again.
     */
    public void drain(WorldServer world) {
        List<Entity> entry;
        while ((entry = this.queue.poll()) != null) {
            List<Entity> live = new ArrayList<>(entry.size());
            for (Entity entity : entry) {
                this.pendingUuids.remove(entity.getUniqueID());
                int chunkX = MathHelper.floor(entity.posX / 16.0D);
                int chunkZ = MathHelper.floor(entity.posZ / 16.0D);
                if (world.getChunkProvider().getLoadedChunk(chunkX, chunkZ) != null) {
                    live.add(entity);
                } else {
                    this.droppedUnloaded.incrementAndGet();
                }
            }
            if (!live.isEmpty()) {
                this.drained.addAndGet(live.size());
                world.loadEntities(live);
            }
        }
    }
}
