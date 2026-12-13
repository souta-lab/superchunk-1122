// Transcribed from: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/worldgen/FeatureRegionReads.java
// Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
package dev.superchunk.worldgen;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Recording of features that reach past the chunks a decorating feature may touch
 * (q-0243 Wave D transcription; auxiliary class only, no mixin).
 *
 * <p>Upstream (1.21) mechanism: while a chunk is decorated, {@code WorldGenRegion} lets a
 * feature read chunks within 8 of the decorated chunk and write within 1. A feature
 * configured to reach farther either throws from {@code getChunk} (failing the whole chunk
 * in vanilla) or has its far writes dropped with one log line per block. Upstream skips
 * such a feature in that chunk and rate-limits the logging (first event, then a count at
 * most every 10 minutes).
 *
 * <p>1.12.2 has no {@code WorldGenRegion} and no region refusal: the world handed to
 * {@code Biome.decorate} is the live {@code World}, and {@code World.getChunk} goes through
 * {@code ChunkProviderServer.provideChunk}, which synchronously generates the neighbour
 * instead of refusing it. There is therefore no exception to catch and no dropped write to
 * rate-limit, and no mixin can reproduce upstream's skip-the-feature behaviour on 1.12.2
 * (see the q-0243 report). What is transcribed is the recording half: the same tally
 * mechanics (first event logged, then counts at most every {@link #INTERVAL_NANOS}), keyed
 * by feature name (1.12.2 features are {@code WorldGenerator} instances, not registered
 * placed features, so callers pass a name), plus the region-bound predicates other
 * decoration code can use to detect out-of-neighbourhood access itself.
 *
 * <p>Kill switch {@code -Dsuperchunk.worldgen.skipOutOfRegionFeatures=false} is kept for
 * parity with upstream (it gates the upstream skip; here nothing consumes it yet).
 * {@code -Dsuperchunk.worldgen.logEveryFarWrite=true} makes {@link #farWrite} return true
 * for every event, as vanilla's per-block lines would.
 */
public final class FeatureRegionReads {

    public static final boolean SKIP_ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.skipOutOfRegionFeatures", "true"));
    public static final boolean LOG_EVERY_FAR_WRITE = Boolean.getBoolean("superchunk.worldgen.logEveryFarWrite");

    /** Upstream decoration read range, in chunks (Chebyshev distance from the decorated chunk). */
    public static final int READ_RANGE_CHUNKS = 8;
    /** Upstream decoration write range, in chunks (Chebyshev distance from the decorated chunk). */
    public static final int WRITE_RANGE_CHUNKS = 1;

    private static final long INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(10);
    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Worldgen");

    private static final long FIRST = -1;
    private static final ConcurrentHashMap<String, Tally> READS = new ConcurrentHashMap<String, Tally>();
    private static final ConcurrentHashMap<String, Tally> FAR_WRITES = new ConcurrentHashMap<String, Tally>();

    private FeatureRegionReads() {
    }

    /** Whether chunk ({@code chunkX}, {@code chunkZ}) lies within Chebyshev distance {@code range} of the decorated chunk. */
    public static boolean withinRange(int chunkX, int chunkZ, int decorX, int decorZ, int range) {
        return Math.abs(chunkX - decorX) <= range && Math.abs(chunkZ - decorZ) <= range;
    }

    /** Whether a read of chunk ({@code chunkX}, {@code chunkZ}) stays inside the decoration read range. */
    public static boolean withinReadRange(int chunkX, int chunkZ, int decorX, int decorZ) {
        return withinRange(chunkX, chunkZ, decorX, decorZ, READ_RANGE_CHUNKS);
    }

    /** Whether a write to chunk ({@code chunkX}, {@code chunkZ}) stays inside the decoration write range. */
    public static boolean withinWriteRange(int chunkX, int chunkZ, int decorX, int decorZ) {
        return withinRange(chunkX, chunkZ, decorX, decorZ, WRITE_RANGE_CHUNKS);
    }

    /**
     * Records a feature reading a chunk outside the decoration read range. Logs the first
     * event per feature and then a count at most every 10 minutes, as upstream does.
     */
    public static void outsideRead(String feature, int chunkX, int chunkZ, int decorX, int decorZ) {
        long count = READS.computeIfAbsent(feature == null ? "" : feature, k -> new Tally()).record();
        if (count == FIRST) {
            LOGGER.warn("[SuperChunk] Feature {} read chunk [{}, {}] while decorating [{}, {}], beyond the "
                    + "{}-chunk decoration read range. On 1.12.2 the chunk is generated on demand instead of "
                    + "refused, so this is recorded, not rejected. Further reads are counted every 10 minutes.",
                    feature, chunkX, chunkZ, decorX, decorZ, READ_RANGE_CHUNKS);
        } else if (count > 0) {
            LOGGER.warn("[SuperChunk] Feature {} read beyond the decoration read range {} more times.", feature, count);
        }
    }

    /**
     * Records a block write outside the decoration write range; {@code message} describes the
     * write. Returns whether the caller should still log its own line for this event (upstream
     * suppresses vanilla's per-block line after the first, and always when this returns false).
     */
    public static boolean farWrite(String feature, String message) {
        if (LOG_EVERY_FAR_WRITE) {
            return true;
        }
        long count = FAR_WRITES.computeIfAbsent(feature == null ? "" : feature, k -> new Tally()).record();
        if (count == FIRST) {
            LOGGER.warn("[SuperChunk] {} (beyond the {}-chunk decoration write range from the chunk being "
                    + "decorated). Further ones from this feature are counted here every 10 minutes.",
                    message, WRITE_RANGE_CHUNKS);
        } else if (count > 0) {
            LOGGER.warn("[SuperChunk] {} more blocks written too far away{}.", count,
                    feature == null ? "" : ", from " + feature);
        }
        return false;
    }

    /** {@link #FIRST} for the first event, the events since the last line when one is due, else 0. */
    private static final class Tally {
        private final AtomicLong sinceLine = new AtomicLong();
        private volatile long lastLine;
        private volatile boolean logged;

        long record() {
            this.sinceLine.incrementAndGet();
            long now = System.nanoTime();
            if (this.logged && now - this.lastLine < INTERVAL_NANOS) {
                return 0;
            }
            synchronized (this) {
                if (!this.logged) {
                    this.sinceLine.set(0);
                    this.lastLine = now;
                    this.logged = true;
                    return FIRST;
                }
                if (now - this.lastLine >= INTERVAL_NANOS) {
                    this.lastLine = now;
                    return this.sinceLine.getAndSet(0);
                }
            }
            return 0;
        }
    }
}
