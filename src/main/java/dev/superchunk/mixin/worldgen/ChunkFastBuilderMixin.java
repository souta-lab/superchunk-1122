package dev.superchunk.mixin.worldgen;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Replaces the per-block primer conversion loop of
 * {@code Chunk.<init>(World, ChunkPrimer, int, int)} with {@link FastChunkBuilder}.
 *
 * <p>Mixin forbids cancellable {@code @Inject} targets inside constructors ({@code <init>}).
 * Instead we intercept the outer loop bound ({@code for (int j = 0; j < 16; ++j)}, the first
 * {@code intValue = 16} constant in the constructor, after {@code this(worldIn, x, z)} has
 * initialised {@code storageArrays}), fill {@code storageArrays} via {@link FastChunkBuilder},
 * and return {@code 0} so the vanilla triple loop executes zero iterations. With
 * {@code fastChunkBuilder} off, the original bound ({@code 16}) is returned unchanged.
 */
@Mixin(Chunk.class)
public abstract class ChunkFastBuilderMixin {

    @Shadow
    @Final
    private ExtendedBlockStorage[] storageArrays;

    @ModifyConstant(
            method = "<init>(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/ChunkPrimer;II)V",
            constant = @Constant(intValue = 16, ordinal = 0))
    private int superchunk$fastBuild(int original, World world, ChunkPrimer primer, int x, int z) {
        if (!SuperChunkMod.config().fastChunkBuilder()) {
            return original;
        }
        FastChunkBuilder.fill(this.storageArrays, primer, world.provider.hasSkyLight());
        return 0;
    }
}
