package dev.superchunk.notickvd.mixin;

import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinWorld}.
 *
 * <p>Upstream modified the {@code FullChunkStatus} argument passed to
 * {@code Level.markAndNotifyBlock}'s {@code isOrAfter} check, capping it at
 * FULL so block-change listeners fire for no-tick (accessible but not
 * ticking) chunks too.
 *
 * <p>Note (1.12.2): 1.12.2 has no FullChunkStatus. Listener notification in
 * 1.12.2 ({@code World.markAndNotifyBlock} / {@code notifyBlockUpdate}) is
 * gated on the chunk merely being loaded ({@code Chunk.isLoaded()} via
 * {@code setBlockState}), which a no-tick chunk already satisfies once
 * provided. There is therefore nothing to widen; retained as a registered
 * no-op naming the integration point if notification filtering appears.
 */
@Mixin(World.class)
public abstract class MixinWorld {
}
