package dev.superchunk.mixin.worldgen;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceGradientFast;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Random;

/**
 * 1.12.2 port of upstream {@code MixinSurfaceGradientRandom} (§6-29, q-superchunk-port-0297).
 *
 * <p>Upstream optimizes the vertical-gradient bedrock random check in 1.21's
 * {@code SurfaceRules$VerticalGradientCondition}. In 1.12.2 the bedrock vertical gradient
 * ({@code if (j1 <= rand.nextInt(5))}) lives in {@link Biome#generateBiomeTerrain}, which is
 * {@code public final} and called by vanilla {@code Biome.genTerrainBlocks} as well as
 * {@code BiomeHills}, {@code BiomeSavannaMutated}, {@code BiomeSwamp}, {@code BiomeTaiga},
 * and modded biomes that delegate to it.
 *
 * <p>Uses a core cancellable HEAD {@code @Inject} with MCP + SRG dual spellings and
 * {@code remap = false} (never {@code @WrapMethod}, which silently fails to fire under
 * Cleanroom 1.12.2 per the 2026-12-13 firing audit). SRG name {@code func_180628_b} verified
 * against {@code mcp_stable/39} {@code mcp-srg.srg}.
 *
 * <p>Stands down in {@link dev.superchunk.SuperChunkMixinPlugin} when UniversalTweaks
 * ({@code UTSeaLevelBiomeMixin} on {@code Biome.generateBiomeTerrain} / {@code UTFlatBedrockMixin}
 * on {@code ChunkPrimer.setBlockState}), CubicChunks, or OpenTerrainGenerator is present.
 * Kill switch: {@code -Dsuperchunk.worldgen.surfaceGradientRandom=false}.
 */
@Mixin(Biome.class)
public abstract class MixinSurfaceGradientRandom {

    @Inject(method = {
            "generateBiomeTerrain(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/world/chunk/ChunkPrimer;IID)V",
            "func_180628_b(Lnet/minecraft/world/World;Ljava/util/Random;Lnet/minecraft/world/chunk/ChunkPrimer;IID)V"
    }, at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void superchunk$fastSurfaceGradientTerrain(
            World worldIn,
            Random rand,
            ChunkPrimer chunkPrimerIn,
            int x,
            int z,
            double noiseVal,
            CallbackInfo ci) {
        if (SurfaceGradientFast.tryGenerateBiomeTerrain(
                (Biome) (Object) this, worldIn, rand, chunkPrimerIn, x, z, noiseVal)) {
            ci.cancel();
        }
    }
}
