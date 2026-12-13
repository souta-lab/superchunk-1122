package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.Config;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.gen.PlayerChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 1.12.2 transcription of upstream
 * {@code MixinChunkTicketManagerNearbyChunkTicketUpdater}.
 *
 * <p>Upstream clamped {@code DistanceManager.PlayerTicketTracker.updateViewDistance}
 * to the tracker's max distance (the nearest-player simulation tracker cap).
 * 1.12.2 has no per-player ticket tracker and no separate simulation
 * distance; {@link PlayerChunkMap#setViewDistance(int)} is the single watch
 * distance entry point.
 *
 * <p>TODO(1122): the upstream clamp bound came from the tracker's
 * max-distance field, which has no 1.12.2 counterpart. The clamp below uses
 * the notickvd sanity cap instead; re-point it at the real bound if a
 * per-player tracker lands in the 1.12.2 tree.
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinChunkTicketManagerNearbyChunkTicketUpdater {

    @ModifyVariable(method = "setViewDistance", at = @At("HEAD"), argsOnly = true)
    private int superchunk$clampViewDistance(int watchDistance) {
        return MathHelper.clamp(watchDistance, 0, Config.maxViewDistance);
    }
}
