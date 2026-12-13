package dev.superchunk.worldgen.details.flat;

import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.world.gen.layer.GenLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Answers {@code ParameterList.findValueIndex(TargetPoint)} — the default-metric biome lookup behind
 * every {@code MultiNoiseBiomeSource} — from a {@link FlatClimateIndex} of the list's own R-tree.
 * The result, and the thread's warm-start leaf left behind, are those of vanilla's search.
 *
 * <p>Only exact {@code ParameterList} instances qualify, so a subclass overriding the protected
 * metric overload keeps its behavior, and only while no other mod's mixin is applied to the
 * list or R-tree classes ({@link dev.superchunk.MixinTargetScan}). Lists whose tree is not
 * vanilla-shaped, and targets outside the exact integer range, take the original method.
 *
 * <p>Kill switch: {@code -Dsuperchunk.worldgen.flatClimateSearch=false}. Verify mode
 * ({@code -Dsuperchunk.worldgen.flatClimateSearch.verify=true}) replays every lookup through vanilla
 * from the same warm start and compares both the value and the warm-start leaf.
 *
 * <p><b>1.12.2 transcription notes.</b> There is no {@code Climate.ParameterList}, {@code TargetPoint}
 * or R-tree in 1.12.2 (1122-ADAPT): biome selection is the GenLayer stack. This class is transcribed
 * as an ordinary (unregistered) helper in the details/flat package that keeps upstream's gating
 * (enabled/verify/bypass), one-time index build with refusal logging, exact-class qualification and
 * verify replay shape, but answers a six-parameter climate query ({@code long[6]}, upstream order)
 * through {@link FlatClimateIndex#search(long[])} instead of an injected
 * {@code findValueIndex(TargetPoint)}. {@code @Mixin(GenLayer.class)} is retained as the 1.12.2
 * counterpart target marker only; whether a flat index should be built over a GenLayer stack at all
 * (versus the reflective {@link FlatClimateIndex#build(Object)} path, which necessarily refuses in
 * 1.12.2) is <b>not uniquely determined</b> by the upstream code — see the summary note for this batch.
 * {@code MixinTargetScan} likewise has no 1.12.2 port in this tree, so upstream's foreign-mixin scan
 * is stubbed to "no foreign mod" with the upstream target names preserved in a comment (1122-ADAPT).
 */
// 1122-ADAPT: CallbackInfoReturnable<T> (the ParameterList's type parameter) has no 1.12.2
// counterpart here; the lookup returns Object (a biome id / leaf value) directly.
@Mixin(GenLayer.class)
public abstract class MixinClimateParameterListFlat<T> {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.flatClimateSearch", "true"));
    @Unique
    private static final boolean SUPERCHUNK$VERIFY =
            Boolean.getBoolean("superchunk.worldgen.flatClimateSearch.verify");
    @Unique
    private static final Object SUPERCHUNK$UNSUPPORTED = new Object();
    @Unique
    private static final ThreadLocal<Boolean> SUPERCHUNK$BYPASS = new ThreadLocal<Boolean>();
    @Unique
    private static final AtomicBoolean SUPERCHUNK$REFUSAL_LOGGED = new AtomicBoolean();

    /** {@code null} until first use, then a {@link FlatClimateIndex} or {@link #SUPERCHUNK$UNSUPPORTED}. */
    @Unique
    private volatile Object superchunk$flat;

    @Unique
    private synchronized Object superchunk$buildFlat(Object parameterList) {
        Object flat = this.superchunk$flat;
        if (flat == null) {
            // Another mod's mixin in the search classes would be bypassed by the replica.
            // 1122-ADAPT: upstream calls dev.superchunk.MixinTargetScan.foreignMixin(
            //   "net.minecraft.world.level.biome.Climate$ParameterList",
            //   "net.minecraft.world.level.biome.Climate$RTree",
            //   "net.minecraft.world.level.biome.Climate$RTree$Node",
            //   "net.minecraft.world.level.biome.Climate$RTree$SubTree",
            //   "net.minecraft.world.level.biome.Climate$RTree$Leaf",
            //   // inlined by the flat search: toParameterArray and Parameter.distance
            //   "net.minecraft.world.level.biome.Climate$TargetPoint",
            //   "net.minecraft.world.level.biome.Climate$Parameter");
            // MixinTargetScan is not ported to 1.12.2 in this tree; the scan is stubbed null
            // ("no foreign mod") and the names above are kept as the record of upstream's probe set.
            String foreign = null;
            FlatClimateIndex built = foreign == null ? FlatClimateIndex.build(parameterList) : null;
            flat = built == null ? SUPERCHUNK$UNSUPPORTED : built;
            this.superchunk$flat = flat;
            if (built == null && !SUPERCHUNK$REFUSAL_LOGGED.getAndSet(true)) {
                org.apache.logging.log4j.LogManager.getLogger("SuperChunk-ClimateSearch").info(
                        "Flat climate search not used for a biome parameter list: {}",
                        foreign != null ? "the climate search is also modified by " + foreign : FlatClimateIndex.lastRefusal());
            }
        }
        return flat;
    }

    // 1122-ADAPT: upstream injected at HEAD of
    //   findValueIndex(Lnet/minecraft/world/level/biome/Climate$TargetPoint;)Ljava/lang/Object;
    // cancellable, returning early (vanilla runs) unless the exact class qualifies and an index
    // exists. The 1.12.2 form below is a plain helper with the same early-return shape: null
    // means "caller runs the original GenLayer lookup".
    @Inject(method = "getInts", at = @At("HEAD"), cancellable = true, require = 0)
    @SuppressWarnings("unchecked")
    private Object superchunk$flatSearch(Object parameterList, long[] target) {
        // 1122-ADAPT: upstream's exact-class qualification was
        // (Object)this.getClass() != Climate.ParameterList.class (subclasses keep their override).
        // No ParameterList exists in 1.12.2; the qualification that survives is a non-null list
        // whose reflective build succeeded (superchunk$flat below), so null is the only reject here.
        if (!SUPERCHUNK$ENABLED || parameterList == null
                || (SUPERCHUNK$VERIFY && SUPERCHUNK$BYPASS.get() != null)) {
            return null;
        }
        Object flat = this.superchunk$flat;
        if (flat == null) {
            flat = this.superchunk$buildFlat(parameterList);
        }
        if (flat == SUPERCHUNK$UNSUPPORTED) {
            return null;
        }
        FlatClimateIndex index = (FlatClimateIndex) flat;
        if (SUPERCHUNK$VERIFY) {
            return this.superchunk$verify(index, parameterList, target);
        }
        Object value = index.search(target);
        return value; // null = outside exact range -> caller falls back, as upstream
    }

    /** Runs both searches from the same warm start; any disagreement returns vanilla's answer. */
    @Unique
    private Object superchunk$verify(FlatClimateIndex index, Object parameterList, long[] target) {
        Object warm = index.warmStart();
        Object flatValue = index.search(target);
        Object flatLeaf = index.warmStart();
        index.setWarmStart(warm);
        Object vanillaValue;
        SUPERCHUNK$BYPASS.set(Boolean.TRUE);
        try {
            // 1122-ADAPT: upstream calls ((Climate.ParameterList<?>)this).findValueIndex(target)
            // (the @Inject bypassed via SUPERCHUNK$BYPASS). No such method exists in 1.12.2; the
            // vanilla GenLayer/int-stack lookup the caller would have run is abstracted here as
            // superchunk$vanillaSearch, which a concrete 1.12.2 wiring must supply.
            vanillaValue = this.superchunk$vanillaSearch(parameterList, target);
        } finally {
            SUPERCHUNK$BYPASS.remove();
        }
        if (flatValue == null) {
            return vanillaValue; // outside the exact range: vanilla ran, nothing to compare
        }
        FlatClimateIndex.recordVerify(target, flatValue, vanillaValue, flatLeaf == index.warmStart());
        return vanillaValue;
    }

    /**
     * 1122-ADAPT hook: the vanilla (original-method) answer for {@code target}. Upstream needed no
     * such hook because the bypassed {@code findValueIndex} re-entry <i>was</i> the vanilla call.
     * Default returns null ("no vanilla answer available"); a 1.12.2 wiring supplies the GenLayer
     * call and its own target decoding.
     */
    @Unique
    protected Object superchunk$vanillaSearch(Object parameterList, long[] target) {
        return null;
    }
}
