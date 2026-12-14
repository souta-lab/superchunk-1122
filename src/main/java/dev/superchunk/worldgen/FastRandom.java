package dev.superchunk.worldgen;

import java.util.Random;

/**
 * Non-atomic drop-in subclass of {@link java.util.Random} for single-threaded worldgen hot paths.
 *
 * <p>Standard {@link java.util.Random} uses an {@code AtomicLong} CAS loop on every {@code next(int)}
 * call and {@code synchronized} on {@code setSeed} and {@code nextGaussian}. Worldgen instances are
 * strictly thread-confined; removing the atomic CAS while preserving the exact 48-bit LCG math
 * produces bit-identical sequences to {@link java.util.Random} at significantly lower CPU cost.
 */
public final class FastRandom extends Random {

    private static final long MULTIPLIER = 0x5DEECE66DL;
    private static final long ADDEND = 0xBL;
    private static final long MASK = (1L << 48) - 1;

    private long seed;
    private double nextNextGaussian;
    private boolean haveNextNextGaussian;

    public FastRandom(long seed) {
        super(0L);
        setSeed(seed);
    }

    /**
     * Unseeded, mirroring {@link Random#Random()}: the initial state is
     * uniquified per instance (the JDK's own uniquifier scheme), so the
     * series is nondeterministic exactly like a vanilla unseeded
     * Random. Used for {@code MapGenBase.rand}, whose vanilla initial
     * state is likewise nondeterministic.
     */
    public FastRandom() {
        super(0L);
        setSeed(seedUniquifier() ^ System.nanoTime());
    }

    private static final java.util.concurrent.atomic.AtomicLong SEED_UNIQUIFIER =
            new java.util.concurrent.atomic.AtomicLong(8682522807148012L);

    private static long seedUniquifier() {
        for (;;) {
            long current = SEED_UNIQUIFIER.get();
            long next = current * 1181783497276652981L;
            if (SEED_UNIQUIFIER.compareAndSet(current, next)) {
                return next;
            }
        }
    }

    @Override
    public void setSeed(long seed) {
        this.seed = (seed ^ MULTIPLIER) & MASK;
        this.haveNextNextGaussian = false;
    }

    @Override
    protected int next(int bits) {
        long nextSeed = (this.seed * MULTIPLIER + ADDEND) & MASK;
        this.seed = nextSeed;
        return (int) (nextSeed >>> (48 - bits));
    }

    /**
     * Exact, bit-identical fast path for {@code nextInt(5)} used in 1.12.2 bedrock vertical
     * gradients ({@code Biome.generateBiomeTerrain}, {@code ChunkGeneratorHell.buildSurfaces}).
     *
     * <p>In {@link Random#nextInt(int)} with bound 5, {@code bits = next(31)} is rejected iff
     * {@code bits - (bits % 5) + 4 < 0} in signed 32-bit arithmetic, which holds iff
     * {@code bits >= 2147483645} ({@code 0x7FFFFFFD}). Avoiding the modulo on rejected values
     * and keeping {@code seed} in a local register produces the exact same sequence and final
     * seed as {@code super.nextInt(5)}.
     */
    public int nextInt5() {
        long s = this.seed;
        int bits;
        do {
            s = (s * MULTIPLIER + ADDEND) & MASK;
            bits = (int) (s >>> 17);
        } while (bits >= 2147483645);
        this.seed = s;
        return bits % 5;
    }

    /**
     * Advances this generator by exactly {@code count} calls to {@code nextInt(5)} without
     * computing remainders, preserving the exact 48-bit LCG state (including the 3/2^31
     * rejection-sampling case {@code bits >= 2147483645}).
     *
     * <p>Used for {@code y >= 5} in {@code Biome.generateBiomeTerrain}, where
     * {@code y <= rand.nextInt(5)} is guaranteed false but the RNG state must advance
     * identically to vanilla.
     */
    public void skipNextInt5(int count) {
        long s = this.seed;
        for (int i = 0; i < count; i++) {
            int bits;
            do {
                s = (s * MULTIPLIER + ADDEND) & MASK;
                bits = (int) (s >>> 17);
            } while (bits >= 2147483645);
        }
        this.seed = s;
    }

    @Override
    public double nextGaussian() {
        if (this.haveNextNextGaussian) {
            this.haveNextNextGaussian = false;
            return this.nextNextGaussian;
        }
        double v1;
        double v2;
        double s;
        do {
            v1 = 2.0 * nextDouble() - 1.0;
            v2 = 2.0 * nextDouble() - 1.0;
            s = v1 * v1 + v2 * v2;
        } while (s >= 1.0 || s == 0.0);
        double multiplier = StrictMath.sqrt(-2.0 * StrictMath.log(s) / s);
        this.nextNextGaussian = v2 * multiplier;
        this.haveNextNextGaussian = true;
        return v1 * multiplier;
    }
}
