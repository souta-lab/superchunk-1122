package dev.superchunk.worldgen;

import java.util.Random;

/**
 * Thread-local {@link Random} isolation for {@link net.minecraft.world.World#setRandomSeed(int, int, int)}.
 *
 * <p>Vanilla {@code World.setRandomSeed(int, int, int)} mutates and returns the shared
 * {@code World.rand} field. Under parallel chunk generation
 * ({@link ParallelOverworldGenerator} / {@code ChunkSystem}), concurrent calls from
 * per-structure-synchronized generators ({@code MapGenVillage}, {@code MapGenScatteredFeature},
 * {@code StructureOceanMonument}, {@code WoodlandMansion}, {@code MapGenEndCity}) and from
 * server-thread {@code World.rand} consumers race on the same {@code Random} instance,
 * corrupting the LCG state between {@code setRandomSeed} and subsequent {@code nextInt} draws
 * and producing non-deterministic phantom structures (q-superchunk-port-0599 seat 1 /
 * q-superchunk-port-0601).
 *
 * <p>Each calling thread owns an isolated {@link Random} seeded with the exact vanilla formula
 * {@code (long) x * 341873128712L + (long) z * 132897987541L + worldSeed + (long) salt}.
 * {@code World.rand} is never mutated, eliminating both inter-worker and worker-vs-server
 * races with zero per-call allocation and bit-exact vanilla LCG parity.
 */
public final class ThreadLocalWorldRandom {

    static final long X_MULTIPLIER = 341873128712L;
    static final long Z_MULTIPLIER = 132897987541L;

    private static final ThreadLocal<Random> THREAD_LOCAL_RANDOM = ThreadLocal.withInitial(Random::new);

    private ThreadLocalWorldRandom() {
    }

    /** Computes the exact vanilla {@code World.setRandomSeed(int, int, int)} LCG seed. */
    public static long computeSeed(int x, int z, long worldSeed, int salt) {
        return (long) x * X_MULTIPLIER + (long) z * Z_MULTIPLIER + worldSeed + (long) salt;
    }

    /**
     * Seeds and returns the calling thread's private {@link Random} using the exact vanilla
     * {@code World.setRandomSeed(int, int, int)} formula.
     */
    public static Random setRandomSeed(int x, int z, long worldSeed, int salt) {
        Random rand = THREAD_LOCAL_RANDOM.get();
        rand.setSeed(computeSeed(x, z, worldSeed, salt));
        return rand;
    }

    /** Clears the calling thread's cached {@link Random} (primarily for tests). */
    public static void clearThreadState() {
        THREAD_LOCAL_RANDOM.remove();
    }
}
