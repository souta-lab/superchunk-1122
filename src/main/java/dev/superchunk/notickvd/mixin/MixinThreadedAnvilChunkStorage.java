package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.Config;
import net.minecraft.world.gen.PlayerChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.MixinThreadedAnvilChunkStorage} (target: 1.21
 * {@code ChunkMap}, the ThreadedAnvilChunkStorage). The 1.12.2 counterpart
 * holder/sender is {@link PlayerChunkMap}.
 *
 * <p>Retained upstream behaviour: the view-distance clamp inside
 * {@code setServerViewDistance} is widened to {@link Config#maxViewDistance}
 * (here: the clamp inside {@code PlayerChunkMap.setViewDistance}).
 *
 * <p>TODO(1122): the remaining upstream hooks have no 1.12.2 counterpart
 * points:
 * <ul>
 *   <li>{@code prepareTickingChunk} getTickingChunk redirect and the
 *       duplicate-send WrapWithCondition - 1.12.2 has no prepare-ticking
 *       stage; sending is PlayerChunkMapEntry.sendToPlayers (see
 *       MixinServerBlockTicking for the ensureChunkCorrectness gate).</li>
 *   <li>{@code prepareAccessibleChunk} RETURN hook that called
 *       onChunkReadyToSend (directly, or via the main-thread executor in
 *       compatibilityMode) - 1.12.2 chunks become sendable when
 *       ChunkProviderServer.provideChunk returns and the entry is created;
 *       the no-tick loader's server-thread provideChunk queue
 *       (PlayerNoTickLoader.loadChunk0) is the 1.12.2 delivery point, and
 *       compatibilityMode currently has no distinct effect on it.</li>
 * </ul>
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinThreadedAnvilChunkStorage {

    @ModifyArg(method = "setViewDistance", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/math/MathHelper;clamp(III)I"), index = 2)
    private int superchunk$modifyMaxViewDistance(int max) {
        return Config.maxViewDistance;
    }
}
