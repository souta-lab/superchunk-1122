package dev.superchunk.mixin.worldgen;

import dev.superchunk.gpu.NetherEndGpuTerrain;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorHell;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes vanilla Nether base terrain ({@code prepareHeights}) through the
 * OpenCL GPU batcher when available. On any fallback signal the injection
 * does not cancel and vanilla generation proceeds unchanged; the later
 * {@code buildSurfaces} / caves / bridge stages are untouched either way.
 */
@Mixin(ChunkGeneratorHell.class)
public abstract class ChunkGeneratorHellMixin {

    // MCP in the RFG dev environment, SRG in the Cleanroom production environment.
    @Inject(method = {"prepareHeights(IILnet/minecraft/world/chunk/ChunkPrimer;)V",
            "func_185936_a(IILnet/minecraft/world/chunk/ChunkPrimer;)V"},
            at = @At("HEAD"), remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$generateBaseTerrain(int x, int z, ChunkPrimer primer, CallbackInfo ci) {
        if (NetherEndGpuTerrain.tryGenerateHell((ChunkGeneratorHell) (Object) this, x, z, primer)) {
            ci.cancel();
        }
    }
}
