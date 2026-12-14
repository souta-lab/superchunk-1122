package dev.superchunk.mixin.worldgen;

import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeDecorator;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.feature.WorldGenMinable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * No-op probe applied after other mixins on decoration/biome-lookup classes so
 * foreign-hook scanners can observe mixin presence on these targets.
 */
@Mixin(value = {
        Biome.class,
        BiomeDecorator.class,
        BiomeProvider.class,
        World.class,
        ChunkGeneratorOverworld.class,
        WorldGenMinable.class
}, priority = Integer.MAX_VALUE)
public abstract class ProbeBiomeLookupMixin {
}
