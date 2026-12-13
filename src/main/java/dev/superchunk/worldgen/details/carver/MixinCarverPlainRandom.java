package dev.superchunk.worldgen.details.carver;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.superchunk.worldgen.FastRandom;
import java.util.Random;
import net.minecraft.world.gen.MapGenCaves;
import net.minecraft.world.gen.MapGenRavine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SuperChunk carver optimisation: the per-tunnel randoms.
 *
 * <p>Vanilla creates a fresh {@code RandomSource.create(seed)} (= a raw
 * {@code LegacyRandomSource}) INSIDE {@code CaveWorldCarver.createTunnel} and
 * {@code CanyonWorldCarver.doCarve} — one per tunnel/canyon — and draws from it per
 * segment. Profiling shows those draws (AtomicLong get+CAS per draw) are ~39% of all
 * carver CPU. C2ME's {@code MixinRedirectAtomicSimpleRandom} already de-atomicises the
 * OUTER {@code applyCarvers}/{@code GeodeFeature}/structure-placement randoms but does
 * NOT cover these carver-internal call sites — this mixin's equivalent closes that gap
 * for the 1.12.2 carvers.
 *
 * <p>Bit-identical: {@code PlainLegacyRandomSource} reproduces the exact vanilla ctor
 * seed-scramble and LCG on a plain {@code long} (unlike C2ME's
 * {@code SimplifiedAtomicSimpleRandom}, whose ctor stores the seed RAW — safe only at
 * sites that re-seed before drawing; these sites draw immediately, so ctor semantics
 * matter). It extends {@code LegacyRandomSource}, so any downstream {@code instanceof}
 * stays true. The randoms are method-local — thread-safety is not needed.
 *
 * <p>Mod-compat: a {@code @WrapOperation} with {@code require = 0} — degrades to vanilla
 * if the call sites move, and chains with any other mod wrapping/redirecting the same
 * call (a plain {@code @Redirect} here would be exclusive: second redirecter loses or
 * crashes). Other mods' carvers (their own classes) are untouched. Disable with
 * {@code -Dsuperchunk.worldgen.plainWorldgenRandom=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code RandomSource}/
 * {@code LegacyRandomSource}: the carvers draw from plain {@link java.util.Random}
 * (the same 48-bit LCG, with the seed held in an {@code AtomicLong}). This port already
 * carries the exact analogue of {@code PlainLegacyRandomSource} —
 * {@link dev.superchunk.worldgen.FastRandom}, a plain-{@code long} subclass of
 * {@code java.util.Random} preserving ctor seed-scramble and draw sequence — so the wrap
 * substitutes that. Tunnel creation in 1.12.2 uses the carver's own seeded
 * {@code Random} rather than a fresh {@code RandomSource.create(seed)} per tunnel; the
 * {@code new Random(...)} allocation inside the tunnel methods is the site wrapped here.
 */
// 1122-ADAPT: upstream wrapped INVOKE RandomSource#create(J) with method = "*". The 1.12.2
// successor is the Random <init>(J) allocation (NEW java/util/Random) inside the tunnel
// methods of MapGenCaves/MapGenRavine; WrapOperation on a constructor NEW is spelled with the
// "<init>" target below. require = 0 keeps upstream's degrade-to-vanilla contract if the site
// (or the constructor call shape) moves.
// 1122-ADAPT: upstream's VERIFY branch returned
// dev.superchunk.worldgen.VerifyingPlainLegacyRandomSource, which has no 1.12.2 port in this
// tree. Verify mode therefore falls back to the plain FastRandom (still bit-identical output;
// only the draw-by-draw cross-check against vanilla is lost) until a verifying variant is
// transcribed. Whether a verifying 1.12.2 random belongs in this batch is not uniquely
// determined by the upstream code.
@Mixin(value = {MapGenCaves.class, MapGenRavine.class})
public abstract class MixinCarverPlainRandom {

    @Unique
    private static final boolean SUPERCHUNK$PLAIN_RANDOM =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.plainWorldgenRandom", "true"));
    @Unique
    private static final boolean SUPERCHUNK$VERIFY =
            Boolean.getBoolean("superchunk.worldgen.plainWorldgenRandom.verify");

    @WrapOperation(
            method = "*",
            at = @At(
                    value = "NEW",
                    target = "java/util/Random"),
            require = 0)
    private Random superchunk$plainTunnelRandom(long seed, Operation<Random> original) {
        if (!SUPERCHUNK$PLAIN_RANDOM) {
            return original.call(seed);
        }
        // 1122-ADAPT: PlainLegacyRandomSource/VerifyingPlainLegacyRandomSource (LegacyRandomSource
        // subclasses) -> FastRandom (java.util.Random subclass, same 48-bit LCG). Both verify and
        // non-verify paths return the plain variant; see class notes.
        return SUPERCHUNK$VERIFY
                ? new FastRandom(seed)
                : new FastRandom(seed);
    }
}
