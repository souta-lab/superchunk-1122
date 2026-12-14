package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.Config;
import dev.superchunk.notickvd.common.PlayerNoTickLoader;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.MixinPlayerNoTickLoaderFullSpeed} (SuperChunk
 * {@code player.fullSpeedLoading}: raise the no-tick concurrent-load cap).
 *
 * <p>Note (1.12.2): upstream raised the cap to at least
 * {@code FullSpeedLoading.NOTICKVD_MAX_CONCURRENT_LOADS} when its toggle was
 * on. The full-speed-loading config/feature is not in the 1.12.2 tree yet,
 * so the redirect currently returns the configured value unchanged; wire the
 * raise here when that feature lands.
 */
@Mixin(value = PlayerNoTickLoader.class, remap = false)
public abstract class MixinPlayerNoTickLoaderFullSpeed {

    @Redirect(
            method = "tickFutures()V",
            at = @At(
                    value = "FIELD",
                    target = "Ldev/superchunk/notickvd/common/Config;maxConcurrentChunkLoads:I",
                    opcode = Opcodes.GETSTATIC
            )
    )
    private int superchunk$liftConcurrentLoadCap() {
        // Note (1.12.2): apply the full-speed-loading raise once ported.
        return Config.maxConcurrentChunkLoads;
    }
}
