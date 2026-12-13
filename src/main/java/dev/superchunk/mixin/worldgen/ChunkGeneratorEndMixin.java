package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.EndIslandCache;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Memoises {@code ChunkGeneratorEnd.getIslandHeightValue} per generator instance with an
 * {@link EndIslandCache}. The vanilla method is a pure function of its arguments and the
 * (immutable after construction) island-noise tables, so cached results are bit-identical.
 *
 * <p>Note: the target method's SRG name is {@code func_185960_a}; the MCP name is used here
 * and translated through the mixin refmap for production runs.
 */
@Mixin(ChunkGeneratorEnd.class)
public abstract class ChunkGeneratorEndMixin {

    @Unique
    private final EndIslandCache superchunk$islandCache = new EndIslandCache();

    @Inject(method = "getIslandHeightValue", at = @At("HEAD"), cancellable = true)
    private void superchunk$islandCacheGet(int islandX, int islandZ, int subX, int subZ,
                                            CallbackInfoReturnable<Float> cir) {
        Float cached = this.superchunk$islandCache.get(islandX, islandZ, subX, subZ);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "getIslandHeightValue", at = @At("RETURN"))
    private void superchunk$islandCachePut(int islandX, int islandZ, int subX, int subZ,
                                            CallbackInfoReturnable<Float> cir) {
        this.superchunk$islandCache.put(islandX, islandZ, subX, subZ, cir.getReturnValue());
    }

}
