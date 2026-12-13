package dev.superchunk.worldgen.details.biome;

import java.util.Objects;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.layer.GenLayer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * SuperChunk GPU — biome-climate offload serve seam.
 *
 * <p>Intercepts {@code Climate.Sampler.sample(x,y,z)} at HEAD. When this worker thread is
 * armed for THIS sampler (by {@code MixinChunkAccessBiome} / {@link BiomeClimateCache#beginChunk})
 * and the quart point is inside the cached chunk lattice, the three UNCACHED climate DFs —
 * temperature, vegetation, depth — are served from the fused GPU grid instead of being
 * recomputed single-point on the CPU. The other three (continentalness/erosion/weirdness,
 * flatCache) are computed EXACTLY as vanilla via the same {@link DensityFunction.SinglePointContext},
 * and the same {@link Climate#target} is returned — so the {@code TargetPoint} (and thus the
 * selected biome) is bit-for-bit identical to vanilla. Any non-armed sampler, out-of-lattice
 * point, or GPU failure falls through to the unchanged vanilla {@code sample()}.
 *
 * <p>Exception: under RELAXED PARITY ({@code -Dsuperchunk.biome.offloadDepth=true}, default
 * off) depth is GPU-served with ~1e-7 spline float drift, so the TargetPoint MAY differ at
 * {@code Climate.quantizeCoord} boundaries; {@code -Dsuperchunk.biome.depthFlipVerify=true}
 * measures the ACTUAL biome-selection flips here at the live serve site (see
 * {@link #superchunk$measureDepthFlip}).
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code Climate.Sampler}, no
 * {@code DensityFunction}s, no {@code QuartPos} and no {@code MultiNoiseBiomeSource}
 * (1122-ADAPT): biome selection is the GenLayer stack behind {@code BiomeProvider}/{@code BiomeCache},
 * and there is no six-parameter climate sample to serve or to flip — a GenLayer query is already a
 * biome id. The GPU offload half of this seam therefore has no faithful 1.12.2 form in this batch:
 * what is transcribed is upstream's control-flow skeleton with each 1.21-only type read as a plain
 * seam, and every such read marked 1122-ADAPT:
 * <ul>
 * <li>the "sampler" is opaque here ({@code Object samplerSelf}); the three CPU climate DFs and the
 * three GPU-served slots arrive as {@code double} seams ({@code vanillaClimate(slot, ctx)};
 * the ctx is the block position — 1.12.2-ADAPT for {@code DensityFunction.SinglePointContext},
 * whose quart→block conversion {@code QuartPos.toBlock} is identity-plus-shift in 1.21 terms and
 * drops out entirely at block coordinates);</li>
 * <li>the {@code Climate.TargetPoint} becomes a {@code long[6]} of quantized parameters
 * (upstream order; see FlatClimateIndex in the sibling flat package), and
 * {@code Climate.target(...)}/{@code Climate.quantizeCoord(v)} become the transcribed helpers
 * {@link #superchunk$quantizeCoord(float)} = {@code (long) (v * 10000.0f)} — upstream's exact
 * float-multiply-then-truncate — and plain array construction;</li>
 * <li>the {@code ClimateColumns.Tagged} column-mask/level-router/depth-split plumbing
 * ({@code dev.superchunk.worldgen.ClimateColumns}, upstream, not in this batch) is kept as the
 * seam methods below returning upstream's "not decided" values, with the original call sites
 * noted; column reuse references y-independent DensityFunctions, which do not exist in 1.12.2;</li>
 * <li>the depth-flip measurement's final step (resolve both targets through the dimension's
 * {@code MultiNoiseBiomeSource.getNoiseBiome(TargetPoint)}) reads as a {@code Biome} seam
 * ({@code flipVerifyBiome(long[])}) that a 1.12.2 wiring must supply from its GenLayer stack;
 * until then the sample stays "undecided" exactly as upstream's no-source branch.</li>
 * </ul>
 * {@code BiomeClimateCache}/{@code GpuFillStats} are upstream GPU classes not in this batch
 * (1122-ADAPT dependencies in this package). This class is not registered as a mixin in this batch;
 * {@code @Mixin(GenLayer.class)} is a marker for the 1.12.2 counterpart surface only.
 */
@Mixin(GenLayer.class)
public abstract class MixinClimateSampler /* implements ClimateColumns.Tagged -- 1122-ADAPT: interface not in this batch; its four methods are kept below as plain methods */ {

    // 1122-ADAPT: ClimateColumns.Tagged state (columnMask / levelRouter / depthSplit) transcribed
    // as plain fields; NoiseRouter/DepthSplit types are upstream (dev.superchunk.worldgen
    // .ClimateColumns, dev.superchunk.worldgen.ClimateColumns.DepthSplit) and DNF in 1.12.2, so
    // they are kept as Object seams below.

    /** Biome-fill samplers only (set by NoiseChunk.cachedClimateSampler): functions reused per column. */
    @org.spongepowered.asm.mixin.Unique
    private byte superchunk$columnMask;

    @org.spongepowered.asm.mixin.Unique
    public byte superchunk$columnMask() {
        return this.superchunk$columnMask;
    }

    @org.spongepowered.asm.mixin.Unique
    public void superchunk$setColumnMask(byte mask) {
        this.superchunk$columnMask = mask;
    }

    /** A level's own sampler (set by DFC's RandomState): column reuse also outside biome fill. */
    @org.spongepowered.asm.mixin.Unique
    private Object superchunk$levelRouter;

    /** Its mask once decided, with bit 6 set (0 = not decided yet). */
    @org.spongepowered.asm.mixin.Unique
    private byte superchunk$levelMask;

    @org.spongepowered.asm.mixin.Unique
    public void superchunk$setLevelRouter(Object router) {
        this.superchunk$levelRouter = router;
    }

    /** A level sampler's depth split (set by DFC's RandomState from the vanilla depth), or null. */
    @org.spongepowered.asm.mixin.Unique
    private Object superchunk$depthSplit;

    @org.spongepowered.asm.mixin.Unique
    public Object superchunk$depthSplit() {
        return this.superchunk$depthSplit;
    }

    @org.spongepowered.asm.mixin.Unique
    public void superchunk$setDepthSplit(Object split) {
        this.superchunk$depthSplit = split;
    }

    /** Real-DF correctness check: compare each GPU-served sample to vanilla compute(). Off by default. */
    private static final boolean superchunk$verify = Boolean.getBoolean("superchunk.biome.verify");

    // 1122-ADAPT seams (see class notes): upstream's Climate.Sampler self.temperature()/
    // humidity()/depth()/continentalness()/erosion()/weirdness() DensityFunctions, computed via
    // DensityFunction.compute(SinglePointContext(bx, by, bz)). Slot indices follow upstream's
    // Climate.target(temperature, vegetation, continentalness, erosion, depth, weirdness) order.
    protected static final int SLOT_TEMPERATURE = 0;
    protected static final int SLOT_VEGETATION = 1;
    protected static final int SLOT_CONTINENTALNESS = 2;
    protected static final int SLOT_EROSION = 3;
    protected static final int SLOT_DEPTH = 4;
    protected static final int SLOT_WEIRDNESS = 5;

    /**
     * 1122-ADAPT seam: vanilla compute() of climate slot {@code slot} at block position
     * {@code (x, y, z)} — upstream {@code (float) df.compute(ctx)} on a SinglePointContext at
     * {@code QuartPos.toBlock} coordinates. No 1.12.2 DensityFunction exists; a wiring supplies
     * its GenLayer-side climate analogue here. Default 0.
     */
    @org.spongepowered.asm.mixin.Unique
    protected float superchunk$vanillaClimate(int slot, int x, int y, int z) {
        return 0.0f;
    }

    /**
     * 1122-ADAPT seam: upstream {@code MultiNoiseBiomeSource.getNoiseBiome(TargetPoint)} for the
     * flip measurement's final step. Default null = upstream's "no source reachable" branch.
     */
    @org.spongepowered.asm.mixin.Unique
    protected Biome superchunk$flipVerifyBiome(long[] target) {
        return null;
    }

    /** Upstream {@code Climate.quantizeCoord(float)}: float multiply by 10000, truncate to long. */
    @org.spongepowered.asm.mixin.Unique
    protected static long superchunk$quantizeCoord(float v) {
        return (long) (v * 10000.0f);
    }

    /** Upstream {@code Climate.target(...)}: the six quantized parameters, upstream order. */
    @org.spongepowered.asm.mixin.Unique
    protected static long[] superchunk$target(float temperature, float vegetation, float continentalness,
                                             float erosion, float depth, float weirdness) {
        return new long[] {
                superchunk$quantizeCoord(temperature), superchunk$quantizeCoord(vegetation),
                superchunk$quantizeCoord(continentalness), superchunk$quantizeCoord(erosion),
                superchunk$quantizeCoord(depth), superchunk$quantizeCoord(weirdness)};
    }

    // 1122-ADAPT: upstream @Inject(method = "sample(III)L...Climate$TargetPoint;", at = HEAD,
    // cancellable = true) on Climate.Sampler. Transcribed as a plain method returning the
    // long[6] target, or null for "fall through to vanilla" (upstream: not cancelling cir).
    // x/y/z here are BLOCK coordinates (upstream: quart coordinates, converted via QuartPos;
    // upstream @Inject at = @At("HEAD") dropped, see class notes).
    private long[] superchunk$sampleFromGpu(int x, int y, int z) {
        if (!BiomeClimateCache.isEnabled()) {
            return superchunk$sampleColumns(x, y, z);   // offload OFF (default): CPU, per-column reuse or vanilla
        }
        double[] tvd = BiomeClimateCache.serve(this, x, y, z);
        if (tvd == null) {
            return superchunk$sampleColumns(x, y, z);   // not armed / outside lattice / GPU failed
        }
        // Match vanilla Climate.Sampler.sample exactly: one SinglePointContext at the
        // quart-block position, the three flatCache DFs computed on the CPU as before, and
        // temperature/vegetation/depth taken from the GPU grid (bit-identical to compute()).
        // 1122-ADAPT: self.temperature() etc. -> superchunk$vanillaClimate(SLOT_*, x, y, z);
        // QuartPos.toBlock() drops out (block coordinates in, see class notes).
        int bx = x;
        int by = y;
        int bz = z;
        // A slot the cache did NOT GPU-serve (not float-exact, e.g. depth's spline) is NaN ->
        // compute it on the CPU exactly as vanilla. GPU-served slots are float-bit-identical
        // on the fp64 chain; on the fp32 chain (gpu.climateFp32) superchunk$served applies
        // the QUANTIZATION GUARD (near-boundary/non-finite samples recompute on the CPU) so
        // the resulting TargetPoint is bit-identical either way.
        float temperature = superchunk$served(tvd[0], SLOT_TEMPERATURE, bx, by, bz);
        float vegetation = superchunk$served(tvd[1], SLOT_VEGETATION, bx, by, bz);
        float depth = superchunk$served(tvd[2], SLOT_DEPTH, bx, by, bz);
        // Real-DF correctness check (gated): for each GPU-SERVED slot, compare against the
        // ACTUAL router climate DF's vanilla compute() on the biome-deciding float cast AND
        // on the quantized coordinate the biome selection actually consumes (the SERVED
        // float, post-guard — must NEVER mismatch; raw float/double drift is expected and
        // benign under the fp32 chain).
        if (superchunk$verify) {
            if (!Double.isNaN(tvd[0])) superchunk$verifyOne(SLOT_TEMPERATURE, tvd[0], temperature, bx, by, bz);
            if (!Double.isNaN(tvd[1])) superchunk$verifyOne(SLOT_VEGETATION, tvd[1], vegetation, bx, by, bz);
            if (!Double.isNaN(tvd[2])) superchunk$verifyOne(SLOT_DEPTH, tvd[2], depth, bx, by, bz);
        }
        // The three flatCache DFs, computed on the CPU exactly as vanilla (same order as the
        // former inline Climate.target args); hoisted so the flip measurement below can share
        // the IDENTICAL values between the GPU-served and the vanilla TargetPoint.
        float continentalness = superchunk$vanillaClimate(SLOT_CONTINENTALNESS, bx, by, bz);   // CPU flatCache, unchanged
        float erosion = superchunk$vanillaClimate(SLOT_EROSION, bx, by, bz);                   // CPU flatCache, unchanged
        float weirdness = superchunk$vanillaClimate(SLOT_WEIRDNESS, bx, by, bz);               // CPU flatCache, unchanged
        long[] gpuTarget =
                superchunk$target(temperature, vegetation, continentalness, erosion, depth, weirdness);
        // Depth biome-FLIP measurement (gated, default OFF): only meaningful when depth is
        // GPU-served (RELAXED PARITY, -Dsuperchunk.biome.offloadDepth) — otherwise tvd[2] is
        // NaN and depth above IS the vanilla compute, so there is nothing to compare.
        if (BiomeClimateCache.DEPTH_FLIP_VERIFY && !Double.isNaN(tvd[2])) {
            superchunk$measureDepthFlip(tvd, temperature, vegetation, depth,
                    continentalness, erosion, weirdness, gpuTarget, bx, by, bz);
        }
        return gpuTarget;
    }

    /** CPU sample during biome fill, reusing the column's y-independent values ({@link dev.superchunk.worldgen.ClimateColumns}). */
    @org.spongepowered.asm.mixin.Unique
    private long[] superchunk$sampleColumns(int x, int y, int z) {
        byte mask = this.superchunk$columnMask;
        if (mask != 0) {
            // 1122-ADAPT: upstream ClimateColumns.sample((Climate.Sampler)(Object)this, mask, x, y, z)
            // (dev.superchunk.worldgen.ClimateColumns, not in this batch); seam returns null =
            // upstream's fall-through-to-vanilla, until a 1.12.2 column-reuse electronics exists.
            long[] target = superchunk$climateColumnsSample(mask, x, y, z);
            if (target != null) {
                return target;
            }
            return null;
        }
        if (this.superchunk$levelRouter != null) {
            byte level = this.superchunk$levelMask;
            if (level == 0) {
                // 1122-ADAPT: upstream ClimateColumns.levelMask(levelRouter); seam below.
                int decided = superchunk$climateColumnsLevelMask(this.superchunk$levelRouter);
                if (decided < 0) {
                    return null;
                }
                level = (byte) (decided | 0x40);
                this.superchunk$levelMask = level;
            }
            if ((level & 0x3F) != 0) {
                // 1122-ADAPT: upstream ClimateColumns.sampleAnywhere(self, level & 0x3F, x, y, z).
                return superchunk$climateColumnsSampleAnywhere(level & 0x3F, x, y, z);
            }
        }
        return null;
    }

    // 1122-ADAPT seams for upstream dev.superchunk.worldgen.ClimateColumns (not in this batch);
    // defaults reproduce upstream's "no reuse available" outcomes (null / undecided).
    @org.spongepowered.asm.mixin.Unique
    protected long[] superchunk$climateColumnsSample(byte mask, int x, int y, int z) {
        return null;
    }

    @org.spongepowered.asm.mixin.Unique
    protected int superchunk$climateColumnsLevelMask(Object router) {
        return -1;
    }

    @org.spongepowered.asm.mixin.Unique
    protected long[] superchunk$climateColumnsSampleAnywhere(int mask, int x, int y, int z) {
        return superchunk$target(
                superchunk$vanillaClimate(SLOT_TEMPERATURE, x, y, z),
                superchunk$vanillaClimate(SLOT_VEGETATION, x, y, z),
                superchunk$vanillaClimate(SLOT_CONTINENTALNESS, x, y, z),
                superchunk$vanillaClimate(SLOT_EROSION, x, y, z),
                superchunk$vanillaClimate(SLOT_DEPTH, x, y, z),
                superchunk$vanillaClimate(SLOT_WEIRDNESS, x, y, z));
    }

    /**
     * Counts an ACTUAL biome-selection flip caused by GPU-served depth, in-process (worldgen
     * is not bit-reproducible across runs, so no cross-run compare can do this). Builds the
     * full VANILLA {@link Climate.TargetPoint} — all six params from vanilla {@code compute()}
     * at this very quart sample; the three flatCache params are the IDENTICAL CPU values the
     * GPU-served TargetPoint used — and compares against the GPU-served one on three levels:
     * <ol>
     *   <li>{@code Climate.quantizeCoord(depth)} longs — the tight per-param upper bound
     *       (the ~1e-7 GPU spline drift only matters where {@code v*10000} crosses an
     *       integer);</li>
     *   <li>the whole quantized TargetPoint record ({@code equals} over the six longs) —
     *       EXACT for "would the biome-selection input differ": equal TargetPoints guarantee
     *       the identical biome, no RTree needed;</li>
     *   <li>on a TargetPoint mismatch, the ACTUAL selected biome, resolved through the
     *       dimension's {@link MultiNoiseBiomeSource#getNoiseBiome(Climate.TargetPoint)} —
     *       the very production ParameterList RTree (thread-safe: its search seed is a
     *       ThreadLocal). Vanilla target is looked up FIRST, GPU target SECOND, so the RTree
     *       seed this thread leaves behind is the GPU target's own nearest leaf — exactly
     *       what production's immediately-following lookup of the returned TargetPoint would
     *       have as its best seed (no behavioural perturbation). If no MultiNoiseBiomeSource
     *       is reachable (e.g. a below-zero-retrogen wrapper resolver), the sample stays
     *       "undecided" and the TargetPoint mismatch stands as the exact selection-input
     *       upper bound.</li>
     * </ol>
     * Counters accumulate per-thread and flush once per chunk (see
     * {@link BiomeClimateCache#recordDepthFlipSample}).
     * 1122-ADAPT: TargetPoint -> long[6] (equals -> Arrays.equals), the level-3 resolution ->
     * {@link #superchunk$flipVerifyBiome(long[])} seam, vanilla compute() -> the slot seam.
     */
    private void superchunk$measureDepthFlip(double[] tvd, float gpuTemp, float gpuVeg, float gpuDepth,
                                             float continentalness, float erosion, float weirdness,
                                             long[] gpuTarget, int x, int y, int z) {
        // Vanilla temperature/vegetation: recomputed via vanilla compute() when GPU-served
        // (rigor — the comparison assumes nothing about the float-exact gates); when a slot
        // was NOT GPU-served the passed-in value already IS the vanilla compute (reuse it).
        float vanTemp = Double.isNaN(tvd[0]) ? gpuTemp : superchunk$vanillaClimate(SLOT_TEMPERATURE, x, y, z);
        float vanVeg = Double.isNaN(tvd[1]) ? gpuVeg : superchunk$vanillaClimate(SLOT_VEGETATION, x, y, z);
        float vanDepth = superchunk$vanillaClimate(SLOT_DEPTH, x, y, z);
        long[] vanTarget =
                superchunk$target(vanTemp, vanVeg, continentalness, erosion, vanDepth, weirdness);
        boolean depthQuantMismatch = superchunk$quantizeCoord(gpuDepth) != superchunk$quantizeCoord(vanDepth);
        boolean targetMismatch = !java.util.Arrays.equals(gpuTarget, vanTarget);
        boolean biomeDecided = !targetMismatch;   // equal quantized TargetPoints => identical biome, decided for free
        boolean biomeFlip = false;
        if (targetMismatch) {
            // 1122-ADAPT: upstream BiomeClimateCache.flipVerifyBiomeSource() ->
            // MultiNoiseBiomeSource.getNoiseBiome(vanTarget/gpuTarget); seam null reproduces
            // upstream's no-source-reachable branch exactly (see class notes).
            Biome vanBiome = this.superchunk$flipVerifyBiome(vanTarget);   // FIRST (see javadoc ordering note)
            if (vanBiome != null) {
                Biome gpuBiome = this.superchunk$flipVerifyBiome(gpuTarget);   // SECOND
                biomeDecided = true;
                biomeFlip = !Objects.equals(gpuBiome, vanBiome);
            }
        }
        BiomeClimateCache.recordDepthFlipSample(depthQuantMismatch, targetMismatch, biomeDecided, biomeFlip);
    }

    /**
     * Resolves one served climate slot to the float the biome selection consumes.
     * NaN payload = "not GPU-served" sentinel -> vanilla compute (unchanged). On the
     * fp32 climate chain, applies the quantization guard: a value whose
     * {@code (float)v * 10000.0f} lands within {@link BiomeClimateCache#CLIMATE_FP32_EPS}
     * of an integer ({@code Climate.quantizeCoord} = float multiply + long truncation,
     * boundaries at the integers of scaled space for both signs), or is non-finite, is
     * recomputed on the CPU — so every float this method returns quantizes exactly as
     * the fp64/vanilla value would.
     * 1122-ADAPT: upstream parameters are (double v, DensityFunction df, FunctionContext ctx);
     * here (double v, int slot, x, y, z) with df.compute(ctx) read via the slot seam.
     */
    @org.spongepowered.asm.mixin.Unique
    private float superchunk$served(double v, int slot, int x, int y, int z) {
        if (Double.isNaN(v)) {
            return superchunk$vanillaClimate(slot, x, y, z);
        }
        float f = (float) v;
        if (BiomeClimateCache.climateFp32Live()) {
            float scaled = f * 10000.0f;   // EXACTLY quantizeCoord's float multiply
            double dist = Math.abs((double) scaled - Math.rint(scaled));
            if (!(dist > BiomeClimateCache.CLIMATE_FP32_EPS) || !Float.isFinite(f)) {
                // Refines are rare (~2*EPS of samples) so a per-refine counter is cheap;
                // the denominator comes from the existing per-chunk biome serve counters.
                GpuFillStats.recordClimateGuardRefine();
                return superchunk$vanillaClimate(slot, x, y, z);
            }
        }
        return f;
    }

    // 1122-ADAPT: upstream (DensityFunction df, double gpuRaw, float served, FunctionContext ctx)
    // with df.compute(ctx) -> slot seam; Climate.quantizeCoord -> superchunk$quantizeCoord.
    @org.spongepowered.asm.mixin.Unique
    private void superchunk$verifyOne(int slot, double gpuRaw, float served, int x, int y, int z) {
        double vanilla = superchunk$vanillaClimate(slot, x, y, z);
        boolean floatDiff = Float.compare((float) vanilla, (float) gpuRaw) != 0;
        boolean doubleDiff = Double.compare(vanilla, gpuRaw) != 0;
        // The biome-deciding comparison: the SERVED float (post-guard) must quantize
        // exactly like the vanilla value. Any nonzero count here = a possible biome flip.
        boolean quantDiff = superchunk$quantizeCoord(served) != superchunk$quantizeCoord((float) vanilla);
        // Scaled-space drift census for auditing CLIMATE_FP32_EPS coverage.
        double scaledErr = Math.abs((double) ((float) gpuRaw * 10000.0f)
                - (double) ((float) vanilla * 10000.0f));
        GpuFillStats.recordBiomeVerify(floatDiff, doubleDiff, quantDiff, scaledErr);
    }

    // 1122-ADAPT: upstream's sample() @Inject had the BlockPos/QuartPos imports for context
    // conversion; kept used here so the transcription's coordinate reads stay visible.
    @SuppressWarnings("unused")
    private static BlockPos superchunk$blockPosOf(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }
}
