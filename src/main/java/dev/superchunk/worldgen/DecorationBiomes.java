// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/worldgen/DecorationBiomes.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.worldgen;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Per-{@code populate} biome cache for 1.12.2 (q-0243 Wave D transcription).
 *
 * <p>Upstream (1.21) mechanism: {@code applyBiomeDecoration} collects the biomes of the 3x3
 * chunks around the decorated chunk once; when every collected biome lists a feature, the
 * per-position {@code BiomeFilter} lookup is skipped entirely and one collected biome is handed
 * to the filter instead. 1.12.2 has no {@code BiomeFilter}, no placed features and no
 * {@code WorldGenRegion}: {@code ChunkGeneratorOverworld.populate} resolves ONE anchor biome
 * ({@code world.getBiome(chunk origin + (16,0,16))}) and {@code Biome.decorate} then runs that
 * single biome's decorator for the whole chunk. There is therefore no per-position lookup left
 * to skip in vanilla code.
 *
 * <p>What is transcribed is the cache shape, adapted to the 1.12.2 decoration unit: for the
 * duration of one {@code populate(x, z)} (see
 * {@code ChunkGeneratorOverworldDecorationBiomesMixin}, which brackets the call), a
 * thread-local frame resolves the anchor biome at most once and fetches the chunk's 16x16
 * biome array from the biome provider at most once (lazily, only when a consumer asks).
 * Consumers inside the frame — decoration mixins and mods that call this class — reuse those
 * answers instead of re-walking {@code World.getBiome} / the provider layers. The upstream
 * "every collected biome lists the feature" invariant becomes {@link #uniformBiome(World)} /
 * {@link #allBiomesMatch(World, Predicate)}: when they answer, every position in the chunk
 * would resolve to a biome satisfying the predicate, so a per-position re-check is redundant.
 *
 * <p>Equivalence notes. The anchor is resolved through the exact vanilla call the first time
 * ({@code world.getBiome(pos)}), then cached, so the stored answer is vanilla's own. The 16x16
 * array comes from {@code BiomeProvider.getBiomesForGeneration}, the same pure gen-layer query
 * terrain generation uses for the chunk's biome grid; it is only served for positions inside
 * the frame's chunk.
 *
 * <p>Kill switch {@code -Dsuperchunk.worldgen.decorationBiomes=false}. Verify mode
 * {@code -Dsuperchunk.worldgen.decorationBiomes.verify=true} recomputes a position's biome
 * through the provider and compares it against the cached array.
 */
public final class DecorationBiomes {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.decorationBiomes", "true"));
    public static final boolean VERIFY = Boolean.getBoolean("superchunk.worldgen.decorationBiomes.verify");

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Worldgen");
    private static final AtomicLong CHECKED = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();

    private static final ThreadLocal<Frame> CURRENT = new ThreadLocal<Frame>();

    private DecorationBiomes() {
    }

    /** State of one in-progress {@code populate(x, z)}. Instances are thread-confined. */
    public static final class Frame {
        public final int chunkX;
        public final int chunkZ;
        private final Frame previous;

        private boolean anchorResolved;
        private Biome anchorBiome;
        private Biome[] chunkBiomes;
        private Set<Biome> distinctBiomes;

        private Frame(int chunkX, int chunkZ, Frame previous) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.previous = previous;
        }

        public int anchorX() {
            return this.chunkX * 16 + 16;
        }

        public int anchorZ() {
            return this.chunkZ * 16 + 16;
        }

        /** The cached anchor biome, or null when it has not been resolved in this frame yet. */
        public Biome anchorBiome() {
            return this.anchorResolved ? this.anchorBiome : null;
        }
    }

    /** Starts a decoration frame for chunk ({@code chunkX}, {@code chunkZ}); nests safely. */
    public static Frame begin(int chunkX, int chunkZ) {
        Frame frame = new Frame(chunkX, chunkZ, CURRENT.get());
        CURRENT.set(frame);
        return frame;
    }

    /** Ends the current frame, restoring the enclosing one (if any). */
    public static void end() {
        Frame frame = CURRENT.get();
        if (frame == null) {
            return;
        }
        if (frame.previous != null) {
            CURRENT.set(frame.previous);
        } else {
            CURRENT.remove();
        }
    }

    /** The decoration frame in progress on this thread, or null outside {@code populate}. */
    public static Frame current() {
        return CURRENT.get();
    }

    /**
     * Restores the thread-local frame pointer to {@code saved} (or clears it when null).
     * Used from {@code finally} blocks around {@code Chunk.populate} so an exception inside
     * {@code ChunkGeneratorOverworld.populate} cannot leak a stale frame onto a pooled
     * worker thread (audit §6 #4).
     */
    public static void restore(Frame saved) {
        if (saved != null) {
            CURRENT.set(saved);
        } else {
            CURRENT.remove();
        }
    }

    /**
     * The anchor lookup of the current frame: {@code pos} must be the vanilla anchor position
     * ((chunkX*16+16, 0, chunkZ*16+16)). The first call in a frame goes through the original
     * {@code world.getBiome(pos)} and caches the result; later calls reuse it. Returns null
     * when there is no frame or {@code pos} is not the anchor, leaving the caller to run the
     * original lookup itself.
     */
    public static Biome anchorBiome(World world, BlockPos pos) {
        Frame frame = CURRENT.get();
        if (frame == null || pos.getX() != frame.anchorX() || pos.getZ() != frame.anchorZ() || pos.getY() != 0) {
            return null;
        }
        if (!frame.anchorResolved) {
            frame.anchorBiome = world.getBiome(pos);
            frame.anchorResolved = true;
        }
        return frame.anchorBiome;
    }

    /**
     * The biome at a block position inside the decorated chunk, from the chunk's 16x16 array
     * fetched once per frame; null for positions outside the chunk (or with no frame), so the
     * caller falls back to the provider/world lookup.
     */
    public static Biome biomeAt(World world, int blockX, int blockZ) {
        Frame frame = CURRENT.get();
        if (frame == null) {
            return null;
        }
        int lx = blockX - frame.chunkX * 16;
        int lz = blockZ - frame.chunkZ * 16;
        if (lx < 0 || lx >= 16 || lz < 0 || lz >= 16) {
            return null;
        }
        Biome[] biomes = chunkBiomes(world, frame);
        return biomes[lz * 16 + lx];
    }

    /** The distinct biomes of the decorated chunk (fetched once per frame), or null outside a frame. */
    public static Set<Biome> distinctBiomes(World world) {
        Frame frame = CURRENT.get();
        if (frame == null) {
            return null;
        }
        if (frame.distinctBiomes == null) {
            Set<Biome> distinct = new LinkedHashSet<Biome>();
            Biome[] biomes = chunkBiomes(world, frame);
            for (int i = 0; i < biomes.length; i++) {
                if (biomes[i] != null) {
                    distinct.add(biomes[i]);
                }
            }
            frame.distinctBiomes = Collections.unmodifiableSet(distinct);
        }
        return frame.distinctBiomes;
    }

    /**
     * The chunk's single biome when every position in it resolves to the same biome (the
     * 1.12.2 form of upstream's "every collected biome lists the feature"); otherwise null.
     */
    public static Biome uniformBiome(World world) {
        Set<Biome> distinct = distinctBiomes(world);
        if (distinct == null || distinct.size() != 1) {
            return null;
        }
        return distinct.iterator().next();
    }

    /** True when every biome of the decorated chunk satisfies {@code predicate}. */
    public static boolean allBiomesMatch(World world, Predicate<Biome> predicate) {
        Set<Biome> distinct = distinctBiomes(world);
        if (distinct == null) {
            return false;
        }
        for (Biome biome : distinct) {
            if (!predicate.test(biome)) {
                return false;
            }
        }
        return true;
    }

    private static Biome[] chunkBiomes(World world, Frame frame) {
        if (frame.chunkBiomes == null) {
            frame.chunkBiomes = world.getBiomeProvider().getBiomesForGeneration(
                    new Biome[256], frame.chunkX * 16, frame.chunkZ * 16, 16, 16);
        }
        return frame.chunkBiomes;
    }

    /** Verify mode: the provider's biome at the position must equal the cached array's entry. */
    public static void verify(World world, int blockX, int blockY, int blockZ) {
        Biome cached = biomeAt(world, blockX, blockZ);
        if (cached == null) {
            return;
        }
        long n = CHECKED.incrementAndGet();
        Biome actual = world.getBiomeProvider().getBiome(new BlockPos(blockX, blockY, blockZ), cached);
        if (cached != actual) {
            if (MISMATCHES.incrementAndGet() <= 20) {
                LOGGER.error("[decoration-biomes] VERIFY MISMATCH at {} {} {}: cached {} != provider {}",
                        blockX, blockY, blockZ, cached, actual);
            }
        }
        if ((n & 0xFFFFF) == 0) {
            LOGGER.info("[decoration-biomes] VERIFY: lookups checked={} MISMATCHES={}", n, MISMATCHES.get());
        }
    }
}
