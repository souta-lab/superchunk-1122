package dev.superchunk.worldgen;

import dev.superchunk.SuperChunkMod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Factory behind the §2-26 generator-random redirects: hands the
 * vanilla chunk generators a {@link FastRandom} (bit-identical
 * 48-bit LCG, no atomic CAS) when {@code worldgen.fastRandom} is on,
 * and a plain {@link Random} when it is off. The one-time info log is
 * the firing evidence for the redirects (a generator's random class
 * is not otherwise observable from outside).
 */
public final class GeneratorRandoms {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-WorldGen");
    private static final AtomicBoolean LOGGED = new AtomicBoolean();

    private GeneratorRandoms() {
    }

    public static Random seeded(long seed) {
        if (SuperChunkMod.config() == null || SuperChunkMod.config().fastRandom()) {
            if (LOGGED.compareAndSet(false, true)) {
                LOGGER.info("Generator random: FastRandom installed (worldgen.fastRandom)");
            }
            return new FastRandom(seed);
        }
        return new Random(seed);
    }

    public static Random unseeded() {
        if (SuperChunkMod.config() == null || SuperChunkMod.config().fastRandom()) {
            return new FastRandom();
        }
        return new Random();
    }
}
