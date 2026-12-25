package dev.superchunk.mixin.server;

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
 * Defence in depth for the EntityTracker populate race
 * (q-superchunk-port-0468/0473, design sc-fixdesign0470-1221 §3.2).
 *
 * <p>The primary fix is confinement: {@code EntitySpawnDeferMixin} queues
 * off-thread {@code WorldServer.spawnEntity} calls into
 * {@code PendingEntitySpawns} and drains them on the server thread, so the
 * tracker is only touched from the server thread. This mixin is NOT the
 * primary fix and must not be read as one:
 *
 * <ul>
 *   <li>The {@code entries} swap below replaces the tracked-entry set with a
 *   concurrent set at construction. In the 0468 K2 leg that swap did NOT
 *   survive to runtime — the live set was a fastutil
 *   {@code ObjectOpenHashSet}, most likely substituted afterwards by a
 *   required compatibility mod (StellarCore's entitytracker mixin) — so the
 *   swap's win/loss against other mods must never be load-bearing.</li>
 *   <li>B-lite: {@code tick()} holds {@link #superchunk$trackLock} for its
 *   whole scan, and a {@code track(Entity)} call that still arrives off the
 *   server thread (a path that bypasses {@code spawnEntity}, e.g. another
 *   mod calling the tracker directly) takes the same lock and is counted /
 *   logged, so even that residual path cannot structurally mutate the
 *   tracked set concurrently with the scan. The lock is reentrant and only
 *   ever taken around tracker operations, so it cannot invert against
 *   {@code genLock} / {@code populateRegionLock}, which are never held
 *   while waiting on it from the populate side beyond a single track call.</li>
 * </ul>
 */
@Mixin(EntityTracker.class)
public abstract class EntityTrackerSyncMixin {

    @Mutable
    @Shadow
    @Final
    private Set<EntityTrackerEntry> entries;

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
