package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.ChunkTicketManagerExtension;
import dev.superchunk.notickvd.common.NoTickSystem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.gen.PlayerChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinChunkTicketManager},
 * which targeted 1.21 {@code DistanceManager}. The 1.12.2 counterpart that
 * owns per-player chunk tickets is {@link PlayerChunkMap}.
 *
 * <p>Mapping notes:
 * <ul>
 *   <li>Upstream player source hooks fired inside
 *       {@code DistanceManager.addPlayer/removePlayer} (called from ChunkMap
 *       on section crossing). 1.12.2 {@code PlayerChunkMap.addPlayer} /
 *       {@code removePlayer} are called on join/leave and section crossing by
 *       {@code updateChunks}; hooks are placed at RETURN here.</li>
 *   <li>Upstream tick hooks hung off {@code DistanceManager.runAllUpdates}
 *       HEAD/RETURN (before/after ticket ticks). 1.12.2 {@code updateChunks}
 *       is the per-pass equivalent used here.</li>
 *   <li>Upstream {@code updatePlayerTickets} was overwritten to widen the
 *       watch distance by one (sim-distance tracker separately clamped).
 *       1.12.2 {@code setViewDistance} directly drives the sending radius, so
 *       the original is kept and the no-tick widening is fed at RETURN
 *       instead of overwriting.</li>
 *   <li>TODO(1122): upstream also fed a SchedulingManager priority band
 *       (SuperChunk player.priorityBias) and used a simulation-distance
 *       tracker. Neither exists in the 1.12.2 tree yet (separate delivery
 *       work); the band feeds are dropped, TODO to re-add beside them.</li>
 * </ul>
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinChunkTicketManager implements ChunkTicketManagerExtension {

    @Unique
    private NoTickSystem superchunk$noTickSystem;

    @Unique
    private long superchunk$ticketTickCounter = -1;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo ci) {
        this.superchunk$noTickSystem = new NoTickSystem((PlayerChunkMap) (Object) this);
    }

    @Inject(method = "addPlayer", at = @At("RETURN"))
    private void superchunk$onPlayerJoin(EntityPlayerMP player, CallbackInfo ci) {
        this.superchunk$noTickSystem.addPlayerSource(new ChunkPos(player.chunkXPos, player.chunkZPos));
    }

    @Inject(method = "removePlayer", at = @At("RETURN"))
    private void superchunk$onPlayerLeave(EntityPlayerMP player, CallbackInfo ci) {
        this.superchunk$noTickSystem.removePlayerSource(new ChunkPos(player.chunkXPos, player.chunkZPos));
    }

    @Inject(method = "updateChunks", at = @At("HEAD"))
    private void superchunk$beforeTick(CallbackInfo ci) {
        this.superchunk$noTickSystem.beforeTicketTicks();
    }

    @Inject(method = "updateChunks", at = @At("RETURN"))
    private void superchunk$onTick(CallbackInfo ci) {
        this.superchunk$noTickSystem.afterTicketTicks();
        this.superchunk$noTickSystem.runPurge(++this.superchunk$ticketTickCounter);
        this.superchunk$noTickSystem.tick();
    }

    @Inject(method = "setViewDistance", at = @At("RETURN"))
    private void superchunk$onViewDistanceSet(int viewDistance, CallbackInfo ci) {
        this.superchunk$noTickSystem.setNoTickViewDistance(viewDistance + 1);
    }

    @Override
    public long c2me$getPendingLoadsCount() {
        return this.superchunk$noTickSystem.getPendingLoadsCount();
    }

    @Override
    public NoTickSystem superchunk$getNoTickSystem() {
        return this.superchunk$noTickSystem;
    }

    @Override
    public void c2me$closeNoTickVD() {
        this.superchunk$noTickSystem.close();
    }
}
