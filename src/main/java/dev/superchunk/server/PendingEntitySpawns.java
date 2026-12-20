package dev.superchunk.server;

import net.minecraft.entity.Entity;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-thread confinement queue for entity spawns requested off the
 * server thread (q-superchunk-port-0473, design sc-fixdesign0470-1221 §3).
 * One instance per world (held by {@code EntitySpawnDeferMixin}).
 *
 * <p>Parallel populate workers reach {@code WorldServer.spawnEntity} via
 * {@code WorldEntitySpawner.performWorldGenSpawning}; executing the spawn on
 * the worker thread mutates {@code EntityTracker}'s non-thread-safe
 * collections concurrently with the server thread's {@code EntityTracker.tick}
 * scan (the ObjectOpenHashSet NPE / "Entity is already tracked!" race of
 * q-superchunk-port-0468). Instead, off-thread spawns are queued here and
 * drained on the server thread at the head of {@code WorldServer.tick},
 * before {@code EntityTracker.tick} runs, restoring vanilla's invariant that
 * the tracker is only ever touched from the server thread — regardless of
 * which collection implementation another mod substituted into it.
 *
 * <p>Dedupe is by entity UUID: the same entity offered twice (e.g. a worker
 * retry) is queued once, which also closes the double-track path behind the
 * K1 "already tracked" IllegalStateException.
 */
public final class PendingEntitySpawns {

    /** One queued spawn: the entity and when it was queued. */
    public static final class Entry {
        public final Entity entity;
        public final long queuedAtNanos;

        Entry(Entity entity, long queuedAtNanos) {
            this.entity = entity;
            this.queuedAtNanos = queuedAtNanos;
        }
    }

    private final ConcurrentLinkedQueue<Entry> queue = new ConcurrentLinkedQueue<Entry>();
    private final Set<UUID> queuedIds = ConcurrentHashMap.newKeySet();

    private final AtomicLong deferred = new AtomicLong();
    private final AtomicLong deduped = new AtomicLong();
    private final AtomicLong drained = new AtomicLong();
    private final AtomicLong droppedUnloaded = new AtomicLong();

    /**
     * Queue an off-thread spawn for server-thread execution.
     *
     * @return true if the entity was queued, false if it was already queued
     *         (duplicate offer, counted in {@link #dedupedCount()})
     */
    public boolean offer(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (!this.queuedIds.add(entity.getUniqueID())) {
            this.deduped.incrementAndGet();
            return false;
        }
        this.queue.offer(new Entry(entity, System.nanoTime()));
        this.deferred.incrementAndGet();
        return true;
    }

    /** Poll the next queued spawn (server thread only, during drain). */
    public Entry poll() {
        Entry entry = this.queue.poll();
        if (entry != null) {
            this.queuedIds.remove(entry.entity.getUniqueID());
        }
        return entry;
    }

    public boolean isEmpty() {
        return this.queue.isEmpty();
    }

    public int size() {
        return this.queue.size();
    }

    public void recordDrained() {
        this.drained.incrementAndGet();
    }

    public void recordDroppedUnloaded() {
        this.droppedUnloaded.incrementAndGet();
    }

    public long deferredCount() {
        return this.deferred.get();
    }

    public long dedupedCount() {
        return this.deduped.get();
    }

    public long drainedCount() {
        return this.drained.get();
    }

    public long droppedUnloadedCount() {
        return this.droppedUnloaded.get();
    }
}
