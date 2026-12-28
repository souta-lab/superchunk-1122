package dev.superchunk.mixin.server;

import dev.superchunk.server.SynchronizedIntHashMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityTracker;
import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.IntHashMap;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Prevents {@link java.util.ConcurrentModificationException} in
 * {@link EntityTracker#tick()} when parallel worldgen populate workers spawn
 * animals via {@code WorldEntitySpawner.performWorldGenSpawning} while the
 * server thread is already ticking tracked entities.
 *
 * <p>Priority contract (q-superchunk-port-0526 / q-superchunk-port-0530):
 * StellarCore 1.6.11's {@code MixinEntityTracker} injects into the same
 * {@code EntityTracker.<init>(WorldServer)} {@code @At("RETURN")} point at the
 * default priority 1000 and unconditionally replaces {@code entries} with a
 * non-thread-safe fastutil {@code ObjectOpenHashSet}. Mixin applies handlers
 * in ascending priority order, so this mixin runs at priority 2000 to execute
 * strictly after StellarCore and re-establish the concurrent set (carrying
 * over whatever elements the earlier handler installed).
 *
 * <p>The {@code trackedEntityHashTable} is replaced in the same handler with
 * a {@link SynchronizedIntHashMap}: vanilla {@code IntHashMap} is not
 * thread-safe, and {@code track()} / {@code untrack()} reach it from
 * ChunkSystem populate workers concurrently with the server thread.
 *
 * <p>Defence in depth for the EntityTracker populate race
 * (q-superchunk-port-0468/0473, design sc-fixdesign0470-1221 \u00a73.2):
 * the primary fix is confinement: {@code EntitySpawnDeferMixin} queues
 * off-thread {@code WorldServer.spawnEntity} calls into
 * {@code PendingEntitySpawns} and drains them on the server thread, so the
 * tracker is only touched from the server thread. This mixin is NOT the
 * primary fix and must not be read as one. B-lite: {@code tick()} holds
 * {@code superchunk$trackLock} for its whole scan, and a {@code track(Entity)}
 * call that still arrives off the server thread (a path that bypasses
 * {@code spawnEntity}, e.g. another mod calling the tracker directly) takes
 * the same lock and is counted / logged, so even that residual path cannot
 * structurally mutate the tracked set concurrently with the scan. The lock
 * is reentrant and only ever taken around tracker operations.
 */
@Mixin(value = EntityTracker.class, priority = 2000)
public abstract class EntityTrackerSyncMixin {

    @Mutable
    @Shadow
    @Final
    private Set<EntityTrackerEntry> entries;

    @Mutable
    @Shadow
    @Final
    private IntHashMap<EntityTrackerEntry> trackedEntityHashTable;

    @Unique
    private static final Logger SUPERCHUNK$LOGGER = LogManager.getLogger("SuperChunk");

    @Unique
    private volatile ReentrantLock superchunk$trackLock;

    @Unique
    private volatile AtomicLong superchunk$offThreadTrackCount;

    @Unique
    private volatile ThreadLocal<Boolean> superchunk$trackLockHeld;

    @Unique
    private void superchunk$ensureSyncFields() {
        if (this.superchunk$trackLock != null
                && this.superchunk$offThreadTrackCount != null
                && this.superchunk$trackLockHeld != null) {
            return;
        }
        synchronized (this) {
            if (this.superchunk$trackLock == null) {
                this.superchunk$trackLock = new ReentrantLock();
            }
            if (this.superchunk$offThreadTrackCount == null) {
                this.superchunk$offThreadTrackCount = new AtomicLong();
            }
            if (this.superchunk$trackLockHeld == null) {
                this.superchunk$trackLockHeld = new ThreadLocal<Boolean>();
            }
        }
    }

    @Inject(method = "<init>(Lnet/minecraft/world/WorldServer;)V", at = @At("RETURN"))
    private void superchunk$concurrentEntries(WorldServer worldIn, CallbackInfo ci) {
        this.superchunk$ensureSyncFields();
        Set<EntityTrackerEntry> concurrent = ConcurrentHashMap.newKeySet();
        if (this.entries != null) {
            concurrent.addAll(this.entries);
        }
        this.entries = concurrent;

        // The hash table is empty at construction time, so a plain swap is
        // lossless; the synchronized subclass protects every later access
        // path, including vanilla-internal lookups.
        this.trackedEntityHashTable = new SynchronizedIntHashMap<EntityTrackerEntry>();
    }

    @Unique
    private boolean superchunk$isServerThread(Entity entity) {
        if (entity == null || !(entity.world instanceof WorldServer)) {
            return true;
        }
        MinecraftServer srv = ((WorldServer) entity.world).getMinecraftServer();
        return srv == null || srv.isCallingFromMinecraftThread();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$lockTickScan(CallbackInfo ci) {
        this.superchunk$ensureSyncFields();
        this.superchunk$trackLock.lock();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void superchunk$unlockTickScan(CallbackInfo ci) {
        ReentrantLock lock = this.superchunk$trackLock;
        if (lock != null && lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }

    @Inject(method = "track(Lnet/minecraft/entity/Entity;)V", at = @At("HEAD"))
    private void superchunk$guardOffThreadTrack(Entity entity, CallbackInfo ci) {
        if (!this.superchunk$isServerThread(entity)) {
            this.superchunk$ensureSyncFields();
            long n = this.superchunk$offThreadTrackCount.incrementAndGet();
            if (n == 1L || n % 100L == 0L) {
                SUPERCHUNK$LOGGER.warn(
                        "SuperChunk: EntityTracker.track called off the server thread (count={}); "
                                + "serializing against tick scan. Off-thread spawns should go through "
                                + "WorldServer.spawnEntity so EntitySpawnDeferMixin can defer them.", n);
            }
            this.superchunk$trackLock.lock();
            this.superchunk$trackLockHeld.set(Boolean.TRUE);
        }
    }

    @Inject(method = "track(Lnet/minecraft/entity/Entity;)V", at = @At("RETURN"))
    private void superchunk$releaseOffThreadTrack(Entity entity, CallbackInfo ci) {
        ThreadLocal<Boolean> held = this.superchunk$trackLockHeld;
        if (held != null && Boolean.TRUE.equals(held.get())) {
            held.set(Boolean.FALSE);
            ReentrantLock lock = this.superchunk$trackLock;
            if (lock != null && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
