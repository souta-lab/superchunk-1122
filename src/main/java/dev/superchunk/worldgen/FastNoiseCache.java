package dev.superchunk.worldgen;

import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Per-instance cache of {@link FastNoiseOctaves} captures (q-superchunk-port-0217).
 *
 * <p>{@link FastNoiseOctaves#fromVanilla} re-reads every octave's permutation
 * table and coordinate offsets through reflection. Noise generation runs per
 * chunk (not per block), but the capture is still pure overhead on every call,
 * so the production wiring in {@code NoiseGeneratorOctavesMixin} goes through
 * this cache instead. Captures are immutable and stateless (the fast kernels
 * keep all scratch in locals), so a cached instance is safe to share across
 * the threads that may generate with the same generator.
 *
 * <p>Negative results (subclassed generators / non-vanilla octave types,
 * where capture cannot be exact) are cached as well, so an ineligible source
 * pays the capture attempt only once.
 */
public final class FastNoiseCache {

    private static final WeakHashMap<NoiseGeneratorOctaves, FastNoiseOctaves> POSITIVE =
            new WeakHashMap<>();
    private static final Set<NoiseGeneratorOctaves> NEGATIVE =
            Collections.newSetFromMap(new WeakHashMap<>());

    private FastNoiseCache() {
    }

    /** Returns the cached/captured fast form of {@code source}, or null if ineligible. */
    public static FastNoiseOctaves get(NoiseGeneratorOctaves source) {
        if (source == null) {
            return null;
        }
        synchronized (POSITIVE) {
            FastNoiseOctaves cached = POSITIVE.get(source);
            if (cached != null) {
                return cached;
            }
            if (NEGATIVE.contains(source)) {
                return null;
            }
            FastNoiseOctaves captured = FastNoiseOctaves.fromVanilla(source);
            if (captured == null) {
                NEGATIVE.add(source);
            } else {
                POSITIVE.put(source, captured);
            }
            return captured;
        }
    }

    /** Test hook: drops every cached capture. */
    public static void clear() {
        synchronized (POSITIVE) {
            POSITIVE.clear();
            NEGATIVE.clear();
        }
    }
}
