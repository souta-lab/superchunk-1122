package dev.superchunk.notickvd.mixin;

import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinWorldChunk}.
 *
 * <p>Upstream modified the setBlock flags in
 * {@code LevelChunk.postProcessGeneration} to clear UPDATE_INVISIBLE and set
 * UPDATE_CLIENTS, so post-processed blocks notify clients even for chunks
 * sent through the no-tick path.
 *
 * <p>Note (1.12.2): 1.12.2 Chunk has no postProcessGeneration stage (generation
 * post-processing runs inside the chunk generators / Chunk.populate on the
 * server thread, before the chunk is sent). The flag behaviour therefore has
 * no hook point here; if a populate-time setBlock pass is added on the
 * 1.12.2 side, apply the same flag transform there:
 * {@code flags &= ~Block.UPDATE_INVISIBLE; flags |= Block.UPDATE_CLIENTS;}
 * (1.12.2 flag constants live on {@code net.minecraft.block.Block} with the
 * same names/shapes).
 */
@Mixin(Chunk.class)
public abstract class MixinWorldChunk {
}
