package dev.superchunk.mixin.chunkio;

import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Mixin;

/**
 * PopulatedSaveGuard anchor (q-superchunk-port-0437 fix).
 *
 * <p>This mixin intentionally declares no members. The guard decision
 * logic that used to live here as {@code public static} methods
 * ({@code superchunk$recordTraceIfEnabled}, {@code superchunk$skipReason},
 * {@code superchunk$drainSkippedChunks}) violated the Mixin rule that
 * static methods in a mixin class must be private, and the
 * PREREG-0435 leg failed to launch with {@code InvalidMixinException}
 * on every run. The logic now lives, unchanged, in the plain class
 * {@code dev.superchunk.chunkio.PopulatedSaveGuardSupport}, which
 * {@code ChunkProviderServerMixin} calls directly. This class stays
 * registered so the mixin configuration entry keeps resolving.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class PopulatedSaveGuardMixin {
}
