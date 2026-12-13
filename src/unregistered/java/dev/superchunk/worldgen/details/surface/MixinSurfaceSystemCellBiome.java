package dev.superchunk.worldgen.details.surface;

import com.llamalad7.mixinextras.sugar.Local;
import dev.superchunk.worldgen.BiomeCellLookup;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Function;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceSystemCellBiome. Upstream replaces
// the biome getter (biomeManager::getBiome, a Function<BlockPos, Holder<Biome>>) handed to the 1.21
// SurfaceRules.Context constructor with BiomeCellLookup.of(biomeManager, getter), skipping BiomeManager
// .getBiome's per-call wrapper allocation. 1.12.2 has no BiomeManager and no SurfaceRules.Context: biomes
// come from BiomeProvider (GenLayer stack) / BiomeCache. The analogous 1.12.2 site is BiomeProvider.
// getBiome(BlockPos) (and getBiomes): the getter type reads Function<BlockPos, Biome> (no Holder wrapper),
// and BiomeCellLookup.of is kept as the upstream dependency (dev.superchunk.worldgen.BiomeCellLookup, not
// ported in this tree -- other batch). The @ModifyArg target names the upstream Context constructor call
// site, kept verbatim because no 1.12.2 constructor takes such a getter; wiring deferred, marked here.

/**
 * The surface rules' biome getter ({@code biomeManager::getBiome}) asks the biome cell path
 * directly first ({@link BiomeCellLookup}), skipping {@code getBiome}'s per-call wrapper allocation.
 * The biomes are the same: the cell path is what {@code getBiome} itself runs whenever it applies.
 */
@Mixin(BiomeProvider.class)
public abstract class MixinSurfaceSystemCellBiome {

    // 1122-ADAPT: upstream modified argument 4 (index = 4) of the SurfaceRules.Context constructor invocation
    // in SurfaceSystem.buildSurface. See header -- target string kept upstream, site has no 1.12.2 form.
    @ModifyArg(method = "buildSurface", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;<init>(Lnet/minecraft/world/level/levelgen/SurfaceSystem;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Ljava/util/function/Function;Lnet/minecraft/core/Registry;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)V"),
            index = 4, require = 0)
    private Function<BlockPos, Biome> superchunk$cellBiomes(Function<BlockPos, Biome> getter,
                                                            @Local(argsOnly = true) BiomeProvider biomeProvider) {
        return BiomeCellLookup.of(biomeProvider, getter);
    }
}
