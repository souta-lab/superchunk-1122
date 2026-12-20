package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.server.PendingEntitySpawns;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Way A of the EntityTracker race fix (q-superchunk-port-0473, design
 * sc-fixdesign0470-1221 §3): server-thread confinement for entity spawns.
 *
 * <p>{@code WorldServer.spawnEntity} called from any thread other than the
 * server thread (in practice ChunkSystem / populate workers running
 * {@code WorldEntitySpawner.performWorldGenSpawning}) is not executed in
 * place; the entity is queued in {@link PendingEntitySpawns} and the caller
 * is told the spawn was accepted, matching vanilla populate behaviour
 * (populate does not branch on the spawn result). The queue is drained on
 * the server thread at the head of {@code WorldServer.tick}, before
 * {@code EntityTracker.tick}, so {@code EntityTracker} — and the other
 * server-thread structures {@code spawnEntity} touches
 * ({@code World.loadedEntityList}, chunk entity lists) — are only ever
 * mutated from the server thread, whatever collection implementation a
 * required compatibility mod substituted into the tracker.
 *
 * <p>On drain, the entity's chunk is re-resolved: if it is no longer loaded
 * the spawn is cancelled and counted in the queue's dropped counter instead
 * of being silently dropped.
 *
 * <p>Controlled by {@code worldgen.deferEntitySpawns} (default on); turning
 * it off restores the pre-fix behaviour exactly, for A/B legs.
 */
@Mixin(WorldServer.class)
public abstract class EntitySpawnDeferMixin {

    @Shadow
    public abstract boolean spawnEntity(Entity entity);

    @Unique
    private final PendingEntitySpawns superchunk$pendingSpawns = new PendingEntitySpawns();

    @Unique
    private boolean superchunk$drainingPendingSpawns;

    @Unique
    private boolean superchunk$isServerThread() {
        MinecraftServer srv = ((WorldServer) (Object) this).getMinecraftServer();
        return srv == null || srv.isCallingFromMinecraftThread();
    }

    @Inject(method = "spawnEntity", at = @At("HEAD"), cancellable = true)
    private void superchunk$deferOffThreadSpawn(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity == null || this.superchunk$drainingPendingSpawns) {
            return;
        }
        if (!SuperChunkMod.config().deferEntitySpawns()) {
            return;
        }
        if (!this.superchunk$isServerThread()) {
            this.superchunk$pendingSpawns.offer(entity);
            // Accepted: populate-side callers do not branch on the result,
            // and a deduped duplicate is by definition already on its way.
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$drainPendingSpawns(CallbackInfo ci) {
        if (this.superchunk$drainingPendingSpawns || !this.superchunk$isServerThread()) {
            return;
        }
        if (this.superchunk$pendingSpawns.isEmpty()) {
            return;
        }
        WorldServer self = (WorldServer) (Object) this;
        this.superchunk$drainingPendingSpawns = true;
        try {
            PendingEntitySpawns.Entry entry;
            while ((entry = this.superchunk$pendingSpawns.poll()) != null) {
                Entity entity = entry.entity;
                int chunkX = (int) Math.floor(entity.posX) >> 4;
                int chunkZ = (int) Math.floor(entity.posZ) >> 4;
                // World#isChunkLoaded(x, z, false) equivalent, in the form
                // this codebase uses elsewhere (LithiumEntityCollisions):
                // isChunkLoaded is protected on World, so a mixin cannot call
                // it on the world reference directly (compile error caught
                // by branch CI in q-0480); getLoadedChunk is public.
                if (self.getChunkProvider().getLoadedChunk(chunkX, chunkZ) == null) {
                    this.superchunk$pendingSpawns.recordDroppedUnloaded();
                    continue;
                }
                this.spawnEntity(entity);
                this.superchunk$pendingSpawns.recordDrained();
            }
        } finally {
            this.superchunk$drainingPendingSpawns = false;
        }
    }
}
