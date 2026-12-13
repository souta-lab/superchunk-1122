package dev.superchunk.worldgen.details.surface;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.superchunk.worldgen.FirstPositionalFloat;
import dev.superchunk.worldgen.ForeignHooks;
import dev.superchunk.mixin.ISurfaceRulesContextAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceGradientRandom. Its target -- the
// 1.21 SurfaceRules$VerticalGradientConditionSource$1VerticalGradientCondition -- does not exist in 1.12.2:
// there are no surface rules and no vertical-gradient conditions (the 1.12.2 surface pass is
// Biome.generateBiomeTerrain, whose top-block depth is a plain int field, not a random band). No unique
// 1.12.2 reading exists, so the class is transcribed with the captured-argument shape kept and the upstream
// type names replaced by Object where they were 1.21-only (SurfaceRules.Context ->
// ISurfaceRulesContextAccess coordinates holder, PositionalRandomFactory -> Object factory passed to
// FirstPositionalFloat), the @Mixin target read onto Biome as holder candidate, and the wiring marked
// deferred. dev.superchunk.worldgen.FirstPositionalFloat / ForeignHooks and dev.superchunk.mixin.
// ISurfaceRulesContextAccess are dependencies from other batches, kept as upstream references.

/**
 * Vertical gradients discard a positional RNG after exactly one nextFloat. Keep the
 * original bounds and probability calculation, then substitute that one float for
 * recognized vanilla factories. Custom factories/subclasses and unavailable seed
 * accessors retain the original call. Disable with surfaceGradientRandom=false.
 *
 * <p>A wrap, not an overwrite: an overwrite at our priority makes every other mod's INVOKE hook in
 * {@code compute} fail ("cannot inject into ... merged by"), which broke every chunk at the surface
 * stage next to Collections of Optimizations' {@code MixinVerticalGradientRandom}. When another mod
 * hooks {@code compute} the original method (with their hook) runs instead.
 */
@Mixin(net.minecraft.world.biome.Biome.class)
public abstract class MixinSurfaceGradientRandom {
    @Unique
    private static final boolean SUPERCHUNK$ENABLED = Boolean.parseBoolean(
            System.getProperty("superchunk.worldgen.surfaceGradientRandom", "true"));

    // Capture by argument type: synthetic field names differ between NeoForge's
    // development recompile and the production Minecraft jar.
    // 1122-ADAPT: SurfaceRules.Context -> Object (the ISurfaceRulesContextAccess coordinates are read off it
    // below, exactly as upstream), PositionalRandomFactory -> Object.
    @Unique private Object superchunk$context;
    @Unique private Object superchunk$randomFactory;
    @Unique private int superchunk$lower;
    @Unique private int superchunk$upper;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void superchunk$captureArguments(CallbackInfo ci,
                                             @Local(argsOnly = true) Object context,
                                             @Local(argsOnly = true) Object factory,
                                             @Local(argsOnly = true, ordinal = 0) int lower,
                                             @Local(argsOnly = true, ordinal = 1) int upper) {
        this.superchunk$context = context;
        this.superchunk$randomFactory = factory;
        this.superchunk$lower = lower;
        this.superchunk$upper = upper;
    }

    /** Stand down when another mod hooks compute ({@link ForeignHooks}). */
    @Unique
    private static byte superchunk$hooks;

    @Unique
    private static boolean superchunk$unhooked() {
        byte state = superchunk$hooks;
        if (state == ForeignHooks.UNKNOWN) {
            state = ForeignHooks.state("The surface-gradient shortcut (VerticalGradientCondition.compute)",
                    "net.minecraft.world.level.levelgen.SurfaceRules$VerticalGradientConditionSource$1VerticalGradientCondition#compute");
            superchunk$hooks = state;
        }
        return state == ForeignHooks.CLEAR;
    }

    @WrapMethod(method = "compute")
    private boolean superchunk$compute(Operation<Boolean> original) {
        if (!superchunk$unhooked()) {
            return original.call();
        }
        ISurfaceRulesContextAccess coordinates = (ISurfaceRulesContextAccess) (Object) this.superchunk$context;
        return FirstPositionalFloat.testGradient(this.superchunk$randomFactory,
                coordinates.superchunk$blockX(), coordinates.superchunk$blockY(), coordinates.superchunk$blockZ(),
                this.superchunk$lower, this.superchunk$upper, SUPERCHUNK$ENABLED);
    }
}
