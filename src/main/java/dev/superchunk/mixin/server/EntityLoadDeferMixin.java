package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.server.PendingEntityLoads;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Layer 2 of the K2 fix (q-superchunk-port-0513; design qp-sc0510-1032
 * section 3.3): {@code WorldServer.loadEntities} confinement.
 *
 * <p>{@code Chunk.onLoad()} calls {@code loadEntities} on whatever
 * thread loaded the chunk. The duplicate-UUID branch inside vanilla
 * {@code canAddEntity} can then run
 * {@code World.removeEntityDangerously} off the server thread, racing
 * {@code World.updateEntities}' mutation of the plain
 * {@code loadedEntityList}. When the call arrives off the server
 * thread (and {@code worldgen.deferEntityLoads} is on, the default),
 * the collection is snapshotted into {@link PendingEntityLoads} and
 * the call is cancelled; the queue drains at the head of
 * {@code WorldServer.tick}, where the identical vanilla code runs
 * serially on the server thread.
 *
 * <p>This is a safety net, not the whole fix: {@code Chunk.onLoad}
 * also adds tile entities and posts {@code ChunkEvent.Load}, which
 * this layer does not cover (design section 3.3). Layer 1 (deferred
 * chunk activation) is the primary confinement and lands separately.
 *
 * <p>The HEAD inject also carries Probe 1 of the K2 capture
 * instrumentation (design section 4): every off-thread
 * {@code loadEntities} call is counted in {@link SuperChunkDiag}
 * before the defer decision, so a leg with the fix flag off still
 * records the route.
 */
@Mixin(WorldServer.class)
public abstract class EntityLoadDeferMixin {

    @Shadow
    public abstract void loadEntities(Collection<Entity> entityCollection);

    @Unique
    private final PendingEntityLoads superchunk$pendingEntityLoads = new PendingEntityLoads();

    @Unique
    private boolean superchunk$drainingPendingLoads;

    @Unique
    private static final AtomicBoolean superchunk$k2ConfigLogged = new AtomicBoolean();

    @Unique
    private boolean superchunk$isServerThread() {
        MinecraftServer srv = ((WorldServer) (Object) this).getMinecraftServer();
        return srv == null || srv.isCallingFromMinecraftThread();
    }

    @Inject(method = "loadEntities", at = @At("HEAD"), cancellable = true)
    private void superchunk$deferLoadEntities(Collection<Entity> entityCollection, CallbackInfo ci) {
        if (this.superchunk$drainingPendingLoads || this.superchunk$isServerThread()) {
            return;
        }
        // K2 capture Probe 1: count (and, under diag, log with stack)
        // every off-thread call, whether or not the defer is enabled.
        SuperChunkDiag.recordK2LoadEntitiesOffThread(entityCollection == null ? 0 : entityCollection.size());
        if (SuperChunkDiag.ENABLED && superchunk$k2ConfigLogged.compareAndSet(false, true)) {
            // K2 capture Probe 3: configuration context for site reachability.
            SuperChunkDiag.LOGGER.info("k2cap config chunkSystem={} prefetch={} deferLoads={}",
                    SuperChunkMod.config().chunkSystemEnabled(),
                    SuperChunkMod.config().prefetchEnabled(),
                    SuperChunkMod.config().deferEntityLoads());
        }
        if (!SuperChunkMod.config().deferEntityLoads() || entityCollection == null || entityCollection.isEmpty()) {
            return;
        }
        this.superchunk$pendingEntityLoads.offer(new ArrayList<>(entityCollection));
        ci.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$drainPendingLoads(CallbackInfo ci) {
        if (this.superchunk$drainingPendingLoads
                || this.superchunk$pendingEntityLoads.isEmpty()
                || !this.superchunk$isServerThread()) {
            return;
        }
        this.superchunk$drainingPendingLoads = true;
        try {
            this.superchunk$pendingEntityLoads.drain((WorldServer) (Object) this);
        } finally {
            this.superchunk$drainingPendingLoads = false;
        }
    }
}
