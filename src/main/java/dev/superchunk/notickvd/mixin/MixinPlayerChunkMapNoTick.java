package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.ChunkTicketManagerExtension;
import dev.superchunk.notickvd.common.NoTickSystem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.util.math.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The live 1.12.2 revival of the DETACHED {@code MixinChunkTicketManager}
 * (whose transcription targeted the 1.21 ticket system, which has no 1.12.2
 * counterpart class). The real 1.12.2 injection points are on
 * {@link PlayerChunkMap} itself:
 *
 * <ul>
 *   <li>{@code addPlayer} / {@code removePlayer} / {@code updateMovingPlayer}
 *       feed the per-player no-tick sources (upstream: DistanceManager player
 *       ticket changes),</li>
 *   <li>{@code setPlayerViewRadius} forwards the view distance,</li>
 *   <li>{@code tick()} brackets the pass with the NoTickSystem's
 *       before/after-ticket-tick queues and drives its scheduler.</li>
 * </ul>
 *
 * The {@link NoTickSystem} is constructed lazily on first use so worlds that
 * never see a player never pay for it. Application of the whole notickvd
 * module stays gated by {@code SuperChunkMixinPlugin} /
 * {@code notickvd.MixinPlugin} ({@code notickvd.enabled}).
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinPlayerChunkMapNoTick implements ChunkTicketManagerExtension {

    @Shadow
    private int playerViewRadius;

    @Unique
    private NoTickSystem superchunk$noTickSystem;

    @Unique
    private final Map<UUID, ChunkPos> superchunk$sourcePositions = new HashMap<>();

    @Unique
    private NoTickSystem superchunk$system() {
        if (this.superchunk$noTickSystem == null) {
            this.superchunk$noTickSystem = new NoTickSystem((PlayerChunkMap) (Object) this);
            this.superchunk$noTickSystem.setNoTickViewDistance(this.playerViewRadius);
        }
        return this.superchunk$noTickSystem;
    }

    @Unique
    private static ChunkPos superchunk$chunkPosOf(EntityPlayerMP player) {
        return new ChunkPos((int) player.posX >> 4, (int) player.posZ >> 4);
    }

    @Inject(method = "addPlayer", at = @At("TAIL"))
    private void superchunk$addNoTickSource(EntityPlayerMP player, CallbackInfo ci) {
        ChunkPos pos = superchunk$chunkPosOf(player);
        this.superchunk$sourcePositions.put(player.getUniqueID(), pos);
        superchunk$system().addPlayerSource(pos);
    }

    @Inject(method = "removePlayer", at = @At("HEAD"))
    private void superchunk$removeNoTickSource(EntityPlayerMP player, CallbackInfo ci) {
        ChunkPos pos = this.superchunk$sourcePositions.remove(player.getUniqueID());
        if (pos != null && this.superchunk$noTickSystem != null) {
            this.superchunk$noTickSystem.removePlayerSource(pos);
        }
    }

    @Inject(method = "updateMovingPlayer", at = @At("TAIL"))
    private void superchunk$moveNoTickSource(EntityPlayerMP player, CallbackInfo ci) {
        ChunkPos current = superchunk$chunkPosOf(player);
        ChunkPos previous = this.superchunk$sourcePositions.get(player.getUniqueID());
        if (previous == null) {
            this.superchunk$sourcePositions.put(player.getUniqueID(), current);
            superchunk$system().addPlayerSource(current);
        } else if (!previous.equals(current)) {
            this.superchunk$sourcePositions.put(player.getUniqueID(), current);
            NoTickSystem system = superchunk$system();
            system.removePlayerSource(previous);
            system.addPlayerSource(current);
        }
    }

    @Inject(method = "setPlayerViewRadius", at = @At("TAIL"))
    private void superchunk$forwardViewRadius(int radius, CallbackInfo ci) {
        superchunk$system().setNoTickViewDistance(radius);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$beforeNoTickTicks(CallbackInfo ci) {
        if (this.superchunk$noTickSystem != null) {
            this.superchunk$noTickSystem.beforeTicketTicks();
            this.superchunk$noTickSystem.tick();
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void superchunk$afterNoTickTicks(CallbackInfo ci) {
        if (this.superchunk$noTickSystem != null) {
            this.superchunk$noTickSystem.afterTicketTicks();
        }
    }

    @Override
    public long c2me$getPendingLoadsCount() {
        return this.superchunk$noTickSystem == null ? 0L : this.superchunk$noTickSystem.getPendingLoadsCount();
    }

    @Override
    public int c2me$getManagedChunksCount() {
        return this.superchunk$noTickSystem == null ? 0 : this.superchunk$noTickSystem.getManagedChunksCount();
    }

    @Override
    public boolean c2me$isNoTickOnlyChunk(int x, int z) {
        if (this.superchunk$noTickSystem == null || this.superchunk$noTickSystem.getManagedChunksCount() == 0) {
            return false;
        }
        // A player entry means vanilla watches (and ticks) this chunk; the
        // entry check comes first so a stale loader snapshot can never
        // suppress a watched chunk.
        if (((PlayerChunkMap) (Object) this).getEntry(x, z) != null) {
            return false;
        }
        return this.superchunk$noTickSystem.isManagedChunk(x, z);
    }

    @Override
    public void c2me$closeNoTickVD() {
        if (this.superchunk$noTickSystem != null) {
            this.superchunk$noTickSystem.close();
        }
    }

    @Override
    public NoTickSystem superchunk$getNoTickSystem() {
        return superchunk$system();
    }
}
