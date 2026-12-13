package dev.superchunk.worldgen.details.surface;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import dev.superchunk.mixin.ISurfaceRulesContextAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceDeepRules. Upstream redirects
// SurfaceRules.Context.updateY and SurfaceRule.tryApply inside SurfaceSystem.buildSurface so known deep
// heights skip both calls. 1.12.2 has no SurfaceSystem, no rule Context and no tryApply: replaceBiomeBlocks
// calls Biome.generateBiomeTerrain per column (whole-column write, no per-block rule application to
// shortcut). There is therefore no 1.12.2 call site to redirect; the two redirect methods below are
// transcribed with their bodies intact (the deep-table lookup, the skippedY bookkeeping, the VERIFY path)
// onto adapted parameter types -- the rule context as Object carrying DeepSurfaceRules.ContextState +
// ISurfaceRulesContextAccess (upstream accessor interfaces, other-batch dependencies), the chunk as
// ChunkPrimer -- and the @Mixin target read onto ChunkGeneratorOverworld. Wiring these to a 1.12.2 site
// needs the rule-source shim noted in DeepSurfaceRules; marked here rather than guessed.

/**
 * {@link DeepSurfaceRules}: below the preliminary surface, a block whose rule answer the table knows skips
 * {@code updateY}, and its {@code tryApply} returns the table's answer; vanilla then writes it as before.
 *
 * <p>{@code @Redirect} rather than {@code @WrapOperation}: these run for every block of every column, and a wrapped
 * call passes its arguments to the original as a boxed array, which cost more than the rules it skipped.
 */
@Mixin(ChunkGeneratorOverworld.class)
public abstract class MixinSurfaceDeepRules {

    // 1122-ADAPT: upstream redirected Context.updateY(IIIIII)V in SurfaceSystem.buildSurface, capturing
    // RandomState / WorldGenerationContext / RuleSource locals. Here the context is the held state object
    // and randomState/generation/rules are the captured Objects of the same roles (see header).
    @Redirect(method = "buildSurface", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;updateY(IIIIII)V"))
    private void superchunk$deepUpdateY(Object context, int stoneDepthAbove, int stoneDepthBelow, int waterHeight,
                                        int blockX, int blockY, int blockZ,
                                        @Local(argsOnly = true) Object randomState,
                                        @Local(argsOnly = true) Object generation,
                                        @Local(argsOnly = true) Object rules) {
        DeepSurfaceRules.ContextState state = (DeepSurfaceRules.ContextState) (Object) context;
        ISurfaceRulesContextAccess access = (ISurfaceRulesContextAccess) (Object) context;
        if (DeepSurfaceRules.ENABLED && (SurfaceTiming.off() & SurfaceTiming.DEEP_RULES) == 0) {
            DeepSurfaceRules.Table table = state.superchunk$deepTable();
            if (table == null) {
                table = DeepSurfaceRules.table(rules, generation, context);
                state.superchunk$setDeepTable(table);
                state.superchunk$setDeepRandoms(new DeepSurfaceRules.Randoms(randomState));
            }
            if (table.at(blockY) != DeepSurfaceRules.UNKNOWN && blockY < access.superchunk$getMinSurfaceLevel()) {
                state.superchunk$setSkippedY(blockY);
                if (DeepSurfaceRules.VERIFY) {
                    access.superchunk$updateY(stoneDepthAbove, stoneDepthBelow, waterHeight, blockX, blockY, blockZ);
                }
                return;
            }
        }
        state.superchunk$setSkippedY(Integer.MIN_VALUE);
        access.superchunk$updateY(stoneDepthAbove, stoneDepthBelow, waterHeight, blockX, blockY, blockZ);
    }

    // 1122-ADAPT: upstream redirected SurfaceRule.tryApply(III) and returned the deep table's resolved answer
    // for a skipped height. The "rule" here is an Object whose tryApply is the upstream SurfaceRule call
    // shape, kept verbatim under the shim note in the header; ChunkPrimer is the write target in 1.12.2.
    @Redirect(method = "buildSurface", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$SurfaceRule;tryApply(III)Lnet/minecraft/world/level/block/state/BlockState;"))
    private IBlockState superchunk$deepTryApply(Object rule, int blockX, int blockY, int blockZ,
                                                @Local Object context) {
        DeepSurfaceRules.ContextState state = (DeepSurfaceRules.ContextState) (Object) context;
        if (state.superchunk$skippedY() != blockY) {
            return ((SurfaceRule1122) rule).tryApply(blockX, blockY, blockZ);
        }
        Object answer = DeepSurfaceRules.resolve(state.superchunk$deepTable().at(blockY), blockX, blockY, blockZ,
                state.superchunk$deepRandoms());
        if (DeepSurfaceRules.VERIFY) {
            IBlockState vanilla = ((SurfaceRule1122) rule).tryApply(blockX, blockY, blockZ);
            DeepSurfaceRules.verify(blockX, blockY, blockZ, answer, vanilla);
            return vanilla;
        }
        return answer == DeepSurfaceRules.NONE ? null : (IBlockState) answer;
    }

    // 1122-ADAPT: minimal stand-in for the 1.21 SurfaceRules.SurfaceRule interface (tryApply(int,int,int) ->
    // BlockState), kept only so the transcribed redirect above keeps upstream's call shape until a wiring
    // pass decides the 1.12.2 rule form. See header.
    private interface SurfaceRule1122 {
        IBlockState tryApply(int blockX, int blockY, int blockZ);
    }
}
