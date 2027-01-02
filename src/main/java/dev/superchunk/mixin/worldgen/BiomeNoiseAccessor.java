package dev.superchunk.mixin.worldgen;

import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@link Biome#GRASS_COLOR_NOISE} for thread-safe per-chunk
 * {@code BiomePlains} decoration counts in
 * {@link BiomeDecoratorDecorationStepCacheMixin} (q-superchunk-port-0711).
 */
@Mixin(Biome.class)
public interface BiomeNoiseAccessor {

    @Accessor("GRASS_COLOR_NOISE")
    static NoiseGeneratorPerlin superchunk$getGrassColorNoise() {
        throw new AssertionError();
    }
}
