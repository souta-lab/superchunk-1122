package dev.superchunk.mixin.worldgen;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the per-block primer conversion loop of
 * {@code Chunk.<init>(World, ChunkPrimer, int, int)} with {@link FastChunkBuilder}.
 *
 * <p>The injection point is {@code HEAD} of the primer constructor. That constructor first
 * delegates to {@code Chunk(World, int, int)}, which initialises every field (including
 * {@code storageArrays}); the {@code HEAD} handler therefore runs with a fully initialised
 * field set and only has to reproduce the primer loop before cancelling the original body.
 * With the {@code fastChunkBuilder} toggle off, the handler returns without cancelling and
 * the vanilla loop runs unchanged.
 */
@Mixin(Chunk.class)
public abstract class ChunkFastBuilderMixin {

    @Shadow
    private ExtendedBlockStorage[] storageArrays;

    @Inject(method = "<init>(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/ChunkPrimer;II)V",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$fastBuild(World world, ChunkPrimer primer, int x, int z, CallbackInfo ci) {
        if (!SuperChunkMod.config().fastChunkBuilder()) {
            return;
        }
        FastChunkBuilder.fill(this.storageArrays, primer, world.provider.hasSkyLight());
        ci.cancel();
    }
}
