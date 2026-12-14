package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceSystemFast;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Random;

/**
 * 1.12.2 port of upstream {@code MixinSurfaceSystemFast} (§6-29, q-superchunk-port-0297).
 *
 * <p>Upstream replaces {@code SurfaceSystem.buildSurface} with a fast column-level surface pass.
 * In 1.12.2, the Overworld surface pass is
 * {@link ChunkGeneratorOverworld#replaceBiomeBlocks(int, int, ChunkPrimer, Biome[])}
 * (SRG {@code func_185977_a}, verified against {@code mcp_stable/39} {@code mcp-srg.srg} —
 * fixing the stale {@code func_180771_a} spelling in the parked transcription).
 *
 * <p>Converted from {@code @WrapMethod} to a core cancellable HEAD {@code @Inject} with MCP +
 * SRG dual spellings and {@code remap = false} per the census &amp; firing-audit contract.
 * Priority {@code 900} ensures {@code MixinSurfaceBuildTiming} (1500) and
 * {@code MixinSurfaceColumnMemoScope} (1000) apply afterwards and bracket both entry and the
 * cancelled early return cleanly.
 *
 * <p>Stands down in {@link dev.superchunk.SuperChunkMixinPlugin} when UniversalTweaks
 * ({@code UTFlatBedrockMixin} / {@code UTSeaLevelBiomeMixin}), CubicChunks, or
 * OpenTerrainGenerator is present. Kill switch: {@code -Dsuperchunk.worldgen.fastSurface=false}.
 */
@Mixin(value = ChunkGeneratorOverworld.class, priority = 900)
public abstract class MixinSurfaceSystemFast {

    @Shadow @Final private World world;
    @Shadow @Final private Random rand;
    @Shadow private NoiseGeneratorPerlin surfaceNoise;
    @Shadow private double[] depthBuffer;

    @Inject(method = {
            "replaceBiomeBlocks(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V",
            "func_185977_a(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V"
    }, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void superchunk$fastSurfacePass(
            int chunkX,
            int chunkZ,
            ChunkPrimer primer,
            Biome[] biomesIn,
            CallbackInfo ci) {
        double[] updatedDepth = SurfaceSystemFast.tryReplaceBiomeBlocks(
                (IChunkGenerator) this,
                this.world,
                this.rand,
                this.surfaceNoise,
                this.depthBuffer,
                chunkX,
                chunkZ,
                primer,
                biomesIn);
        if (updatedDepth != null) {
            this.depthBuffer = updatedDepth;
            ci.cancel();
        }
    }
}
