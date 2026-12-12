package dev.superchunk.mixin.worldgen;

import dev.superchunk.gpu.OverworldGpuTerrain;
import dev.superchunk.worldgen.OverworldCpuTerrain;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkGeneratorOverworld.class)
public abstract class ChunkGeneratorOverworldMixin {

    // MCP in the RFG dev environment, SRG in the Cleanroom production environment.
    // Vanilla has already fetched the biome grid here. Continuing on CPU reuses that same grid.
    @Inject(method = {"setBlocksInChunk(IILnet/minecraft/world/chunk/ChunkPrimer;)V",
            "func_185976_a(IILnet/minecraft/world/chunk/ChunkPrimer;)V"},
            at = {
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/gen/ChunkGeneratorOverworld;generateHeightmap(III)V"),
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/gen/ChunkGeneratorOverworld;func_185978_a(III)V")
            }, remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$generateBaseTerrain(int x, int z, ChunkPrimer primer, CallbackInfo ci) {
        if (OverworldGpuTerrain.tryGenerate((ChunkGeneratorOverworld) (Object) this, x, z, primer)) {
            ci.cancel();
        }
    }

    // CPU fallback (q-superchunk-port-0220, residual R1 of q-0217): when the GPU
    // bridge above did not take the chunk, vanilla has just run generateHeightmap
    // (through the fast-noise wiring when worldgen.fastNoise is on) and the density
    // grid sits in the generator's heightMap field. The air-skipping interpolation
    // then replaces the remainder of setBlocksInChunk; on any capture failure it
    // declines and vanilla's own interpolation runs.
    @Inject(method = {"setBlocksInChunk(IILnet/minecraft/world/chunk/ChunkPrimer;)V",
            "func_185976_a(IILnet/minecraft/world/chunk/ChunkPrimer;)V"},
            at = {
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/gen/ChunkGeneratorOverworld;generateHeightmap(III)V", shift = At.Shift.AFTER),
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/gen/ChunkGeneratorOverworld;func_185978_a(III)V", shift = At.Shift.AFTER)
            }, remap = false, cancellable = true, require = 1, allow = 1)
    private void superchunk$setBlocksCpuAirSkipping(int x, int z, ChunkPrimer primer, CallbackInfo ci) {
        if (OverworldCpuTerrain.trySetBlocksAfterHeightmap((ChunkGeneratorOverworld) (Object) this, primer)) {
            ci.cancel();
        }
    }
}
