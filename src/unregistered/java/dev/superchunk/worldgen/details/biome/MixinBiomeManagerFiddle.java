package dev.superchunk.worldgen.details.biome;

import net.minecraft.world.biome.BiomeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Avoids signed remainder and its negative-value correction in all 24 biome jitter samples. */
@Mixin(BiomeProvider.class)
public abstract class MixinBiomeManagerFiddle {
    @Unique
    private static final boolean SUPERCHUNK$FIDDLE_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.biomeFiddle", "true"));

    // 1122-ADAPT: upstream @Redirect on BiomeManager#getFiddle's
    //   Ljava/lang/Math;floorMod(JI)I invoke (divisor 1024).
    // 1.12.2 has no BiomeManager/getFiddle and no such invoke to redirect: GenLayerZoom's corner
    // picks use net.minecraft.util.math.MathHelper / Random.nextInt instead. The redirect target
    // name below (method = "getBiome") is therefore a placeholder marker only -- this class is not
    // registered as a mixin in this batch. What does transcribe 1:1 is the body: when enabled and
    // the divisor is the power-of-two 1024, route through BiomeFiddleMath.floorMod1024 (upstream
    // dev.superchunk.worldgen.BiomeFiddleMath, not in this batch -- 1122-ADAPT dependency);
    // otherwise Math.floorMod. A 1.12.2 wiring that needs the fast modulus should call
    // superchunk$powerOfTwoModulus directly at its (hypothetical) floorMod sites.
    @Redirect(method = "getBiome", at = @At(value = "INVOKE", target = "Ljava/lang/Math;floorMod(JI)I"), require = 0)
    private static int superchunk$powerOfTwoModulus(long value, int divisor) {
        return SUPERCHUNK$FIDDLE_ENABLED && divisor == 1024
                ? BiomeFiddleMath.floorMod1024(value) : Math.floorMod(value, divisor);
    }
}
