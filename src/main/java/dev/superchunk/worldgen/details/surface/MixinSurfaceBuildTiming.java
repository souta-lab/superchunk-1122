package dev.superchunk.worldgen.details.surface;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceTiming;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import org.spongepowered.asm.mixin.Mixin;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceBuildTiming. Upstream wraps
// SurfaceSystem.buildSurface(RandomState, BiomeManager, Registry<Biome>, boolean, WorldGenerationContext,
// ChunkAccess, NoiseChunk, SurfaceRules.RuleSource) at priority 1500 so it is the outer wrapper.
// 1.12.2 has no SurfaceSystem: the surface pass is ChunkGeneratorOverworld.replaceBiomeBlocks(int, int,
// ChunkPrimer, Biome[]) (func_180771_a) -- the per-column Biome.generateBiomeTerrain loop driven from the
// generator -- so the wrap target and signature are read onto that method. The chunk coordinates for
// SurfaceTiming.half come from the (x, z) arguments instead of chunk.getPos(). The higher priority is
// kept so this wrapper stays outside MixinSurfaceSystemFast's copy. Not registered as a mixin in this
// batch (normal class in dev.superchunk.worldgen.details.surface), per the transcription task.

/**
 * {@link SurfaceTiming}: times each chunk's {@code buildSurface} when {@code -Dsuperchunk.debug.surfaceTiming=true}. A higher
 * priority than {@code MixinSurfaceSystemFast}'s, so this wrapper is the outer one and times that copy too.
 */
@Mixin(value = ChunkGeneratorOverworld.class, priority = 1500)
public abstract class MixinSurfaceBuildTiming {

    // 1122-ADAPT: upstream wrapped buildSurface(...) with the 8-argument 1.21 signature; see header.
    @WrapMethod(method = {"replaceBiomeBlocks(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V",
            "func_180771_a(IILnet/minecraft/world/chunk/ChunkPrimer;[Lnet/minecraft/world/biome/Biome;)V"}, require = 0)
    private void superchunk$timeSurface(int x, int z, ChunkPrimer primer, Biome[] biomes, Operation<Void> original) {
        if (!SurfaceTiming.ENABLED) {
            original.call(x, z, primer, biomes);
            return;
        }
        SurfaceTiming.time(SurfaceTiming.half(x, z),
                () -> original.call(x, z, primer, biomes));
    }
}
