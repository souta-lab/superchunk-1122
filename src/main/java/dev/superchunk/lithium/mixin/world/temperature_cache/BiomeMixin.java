package dev.superchunk.lithium.mixin.world.temperature_cache;

import dev.superchunk.lithium.common.world.BiomeTemperatureNoiseCache;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.12.2 port of Lithium's {@code world.temperature_cache}:
 * caches the {@code (x, z)} Perlin noise evaluation in {@link Biome#getTemperature(BlockPos)}
 * for {@code y > 64} in a thread-local 1024-entry direct-mapped cache.
 * Bit-identical to vanilla {@code Biome.getTemperature(BlockPos)}.
 */
@Mixin(Biome.class)
public abstract class BiomeMixin {

    @Shadow
    @Final
    protected static NoiseGeneratorPerlin TEMPERATURE_NOISE;

    @Shadow
    public abstract float getDefaultTemperature();

    @Inject(method = "getTemperature", at = @At("HEAD"), cancellable = true)
    private void superchunk$getTemperatureCached(BlockPos pos, CallbackInfoReturnable<Float> cir) {
        int y = pos.getY();
        if (y > 64) {
            float f = BiomeTemperatureNoiseCache.getNoise(TEMPERATURE_NOISE, pos.getX(), pos.getZ());
            cir.setReturnValue(this.getDefaultTemperature() - (f + (float) y - 64.0F) * 0.05F / 30.0F);
        } else {
            cir.setReturnValue(this.getDefaultTemperature());
        }
    }
}
