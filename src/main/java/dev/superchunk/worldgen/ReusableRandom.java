// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinXoroshiroReseedInPlace.java
// Transcribed (mechanism) also from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/mixin/MixinPlainWorldgenRandomSites.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.worldgen;

import java.util.Random;

/**
 * Allocation-free reseed for decoration work on 1.12.2 (q-0243 Wave D transcription).
 *
 * <p>Upstream (1.21) mechanisms: {@code XoroshiroRandomSource.setSeed} allocated a fresh
 * {@code Xoroshiro128PlusPlus} (plus a seed record) on every reseed — and worldgen reseeds
 * constantly — so SuperChunk rewrote the two seed longs (and the gaussian reset) into the
 * existing generator in place; and {@code WorldgenRandom} construction sites were swapped
 * for an unsynchronized-{@code setSeed} subclass because JDK 21 has no biased locking.
 *
 * <p>1.12.2 has neither {@code XoroshiroRandomSource} nor {@code WorldgenRandom}: decoration
 * runs on plain {@code java.util.Random}. Its {@code setSeed} already allocates nothing, but
 * it is {@code synchronized} and the LCG state lives behind an {@code AtomicLong} CAS loop
 * on every draw. The 1.12.2-native form of the same trick is therefore: one
 * {@link FastRandom} per thread (already in this tree — bit-identical 48-bit LCG with a
 * plain-long seed and unsynchronized {@code setSeed}/{@code nextGaussian}), reused for every
 * reseed instead of allocating a new {@code Random}. {@link #reseeded(long)} is the in-place
 * reseed: same instance, seed field overwritten, no allocation.
 *
 * <p>Thread-confined by construction: the instance never leaves its thread, so no caller may
 * hand the returned {@code Random} to another thread or store it beyond the current
 * decoration step. {@link #clear()} drops the calling thread's instance (worker shutdown).
 *
 * <p>Disable with {@code -Dsuperchunk.worldgen.reusableRandom=false}; when off,
 * {@link #reseeded(long)} returns a fresh {@link java.util.Random} seeded with the value.
 */
public final class ReusableRandom {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.reusableRandom", "true"));

    private static final ThreadLocal<FastRandom> LOCAL = new ThreadLocal<FastRandom>();

    private ReusableRandom() {
    }

    /** The calling thread's reusable instance, created on first use. Thread-confined: do not share. */
    public static FastRandom get() {
        FastRandom random = LOCAL.get();
        if (random == null) {
            random = new FastRandom(0L);
            LOCAL.set(random);
        }
        return random;
    }

    /**
     * The in-place reseed: returns the calling thread's instance with its seed overwritten
     * (allocation-free), or a fresh {@link java.util.Random} when disabled.
     */
    public static Random reseeded(long seed) {
        if (!ENABLED) {
            return new Random(seed);
        }
        FastRandom random = get();
        random.setSeed(seed);
        return random;
    }

    /** Drops the calling thread's instance entirely (used by tests and worker shutdown). */
    public static void clear() {
        LOCAL.remove();
    }
}
