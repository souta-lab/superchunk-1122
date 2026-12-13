package dev.superchunk.worldgen.details.surface;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Predicate;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceBiomeConditionMemo. Upstream memoizes
// SurfaceRules' BiomeCondition.compute -> Holder.Reference.is(Predicate<ResourceKey<Biome>>) per bound condition.
// 1.12.2 has no SurfaceRules, no Holder and no biome conditions: biomes are registry singletons obtained from
// BiomeProvider (GenLayer stack), so a "biome test" is an identity/equality question about a Biome instance.
// No unique redirect site exists; the memo shape (last biome seen -> its answer, same stand-down when another
// mod hooks the test) is transcribed onto a (Biome, Predicate<Biome>) test, with the @Mixin target read onto
// Biome as the closest 1.12.2 holder. Unresolved wiring is marked here rather than guessed (1122-ADAPT).
// dev.superchunk.MixinTargetScan / dev.superchunk.worldgen.ForeignHooks are upstream dependencies not ported
// in this tree; the unhooked() scan below is kept verbatim in shape (see the stub note there).

/**
 * A surface rule's biome test remembers its answer for the last biome it saw. The rules ask it again for every block
 * of a column near the surface, mostly about the same biome, and each answer is a set lookup of the biome's key:
 * {@code Holder.is(Predicate)} tests the holder's fixed key against the condition's fixed biome set, so the same holder
 * gets the same answer. A bound condition belongs to one chunk's rule context on one thread. Stands down when another
 * mod hooks {@code Holder.Reference.is} or this condition; kill switch {@code -Dsuperchunk.worldgen.surfaceBiomeTestMemo=false}.
 */
@Mixin(Biome.class)
public abstract class MixinSurfaceBiomeConditionMemo {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.surfaceBiomeTestMemo", "true"));

    @Unique
    private static byte superchunk$hooks;

    // 1122-ADAPT: Holder<Biome> -> Biome (1.12.2 biomes are singletons; identity is the memo key upstream too,
    // since the same holder instance recurs).
    @Unique
    private Biome superchunk$lastBiome;
    @Unique
    private boolean superchunk$lastAnswer;

    @Unique
    private static boolean superchunk$unhooked() {
        byte state = superchunk$hooks;
        if (state == dev.superchunk.worldgen.ForeignHooks.UNKNOWN) {
            String foreign = dev.superchunk.MixinTargetScan.foreignMixin(
                    "net.minecraft.world.level.levelgen.SurfaceRules$BiomeConditionSource$1BiomeCondition");
            state = foreign != null ? (foreign.startsWith("<") ? dev.superchunk.worldgen.ForeignHooks.UNKNOWN : dev.superchunk.worldgen.ForeignHooks.HOOKED)
                    : dev.superchunk.worldgen.ForeignHooks.state("The surface biome test memo (Holder.is)",
                            "net.minecraft.core.Holder$Reference#is");
            superchunk$hooks = state;
        }
        return state == dev.superchunk.worldgen.ForeignHooks.CLEAR;
    }

    // 1122-ADAPT: upstream redirected Holder#is(Predicate) inside BiomeCondition.compute. The 1.12.2 test
    // transcribed here is test.test(biome) over the Biome singleton; the redirect target string names the
    // upstream call site because no 1.12.2 call site exists to redirect (wiring deferred with the compile pass).
    @Redirect(method = "compute", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/Holder;is(Ljava/util/function/Predicate;)Z"))
    private boolean superchunk$memoIs(Biome biome, Predicate<Biome> test) {
        if (biome == this.superchunk$lastBiome && biome != null) {
            return this.superchunk$lastAnswer;
        }
        boolean answer = test.test(biome);
        if (SUPERCHUNK$ENABLED && superchunk$unhooked()) {
            this.superchunk$lastBiome = biome;
            this.superchunk$lastAnswer = answer;
        }
        return answer;
    }
}
