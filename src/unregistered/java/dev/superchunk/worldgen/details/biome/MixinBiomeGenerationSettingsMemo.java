package dev.superchunk.worldgen.details.biome;

import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Remembers {@code hasFeature}'s answers per feature object.
 *
 * <p>{@code hasFeature} is a {@code HashSet.contains} of a {@code PlacedFeature}, a record whose
 * hash walks its whole list of placement modifiers on every call. The biome filter asks it for
 * every position a feature is tried at, always with the same few hundred feature objects. The set
 * is built once and a {@code PlacedFeature} is immutable, so the answer for one object never
 * changes; it is kept in a small table indexed by the object's identity hash. An entry is one
 * immutable pair published in a single store, so a race between threads only costs a recomputation.
 * A fresh table that another thread replaces is just an empty table.
 *
 * <p>Kill switch {@code -Dsuperchunk.worldgen.hasFeatureMemo=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code BiomeGenerationSettings} and no
 * {@code hasFeature}/{@code PlacedFeature} (1122-ADAPT): per-biome features are the
 * {@code WorldGenerator}s run by {@code BiomeDecorator}/{@code Biome}, whose lists are likewise
 * fixed for a biome instance's lifetime, so the identity-hash memo shape transcribes directly —
 * only the wrapped call changes: upstream wraps the {@code Set.contains} invoke inside
 * {@code hasFeature}; here the original membership test arrives as a {@code Supplier<Boolean>}
 * (the seam a 1.12.2 wiring supplies from its feature-list contains check), and the
 * {@code Operation<Boolean>} parameter is dropped with it. {@code DecorationBiomes.Answer} is an
 * upstream class not in this batch (1122-ADAPT dependency in this package). {@code @Mixin} is kept
 * with the absent 1.21 target as a marker; this class is not registered as a mixin in this batch.
 * The upstream {@code StageAb.DECORATION_BIOMES} gate ({@code dev.superchunk.diag.StageAb}, not
 * ported) is dropped with this note, as in MixinBiomeFilterArea.
 */
// 1122-ADAPT: targets= string form (upstream @Mixin(BiomeGenerationSettings.class)) because the
// 1.21 class does not exist in 1.12.2; a class-literal reference would not compile here.
@Mixin(targets = "net.minecraft.world.level.biome.BiomeGenerationSettings")
public abstract class MixinBiomeGenerationSettingsMemo {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.hasFeatureMemo", "true"));
    @Unique
    private static final int SUPERCHUNK$SLOTS = 256; // power of two

    /** Answers by identity-hash slot, or null until the first question. */
    @Unique
    private volatile DecorationBiomes.Answer[] superchunk$answers;

    // 1122-ADAPT: upstream
    //   @WrapOperation(method = "hasFeature", at = @At(value = "INVOKE",
    //       target = "Ljava/util/Set;contains(Ljava/lang/Object;)Z"), require = 0)
    //   private boolean superchunk$remembered(Set<?> features, Object feature, Operation<Boolean> original)
    // with the body below verbatim apart from original.call(features, feature) ->
    // original.get() (see class notes).
    private boolean superchunk$remembered(Set<?> features, Object feature,
                                          java.util.function.Supplier<Boolean> original) {
        if (!SUPERCHUNK$ENABLED || feature == null) {
            return original.get().booleanValue();
        }
        DecorationBiomes.Answer[] answers = this.superchunk$answers;
        if (answers == null) {
            answers = new DecorationBiomes.Answer[SUPERCHUNK$SLOTS];
            this.superchunk$answers = answers;
        }
        final int slot = System.identityHashCode(feature) & (SUPERCHUNK$SLOTS - 1);
        final DecorationBiomes.Answer entry = answers[slot];
        if (entry != null && entry.feature == feature) {
            return entry.has;
        }
        final boolean has = original.get().booleanValue();
        answers[slot] = new DecorationBiomes.Answer(feature, has);
        return has;
    }
}
