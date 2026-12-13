package dev.superchunk.latency;

import dev.superchunk.config.PlayerLatency;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SuperChunk {@code dist.latencyMetrics} — proof-metric collector for the player chunk-arrival
 * latency work. Transcribed from upstream 1.21.1 {@code player.latencyMetrics}. Emits one
 * {@code [player-latency]} log line per second per metric:
 *
 * <ol>
 *   <li><b>collect-miss counter</b>: how many send candidates probed inside a tick returned
 *       no ready chunk this second, plus the current pending-chunk backlog (logged from the
 *       PlayerChunkMap mixin via {@link #logCollectStats}).</li>
 *   <li><b>queue-depth gauge</b>: the global c2me work-queue depth bucketed by priority.</li>
 *   <li><b>send-latency</b> p50/p99/max (samples recorded by the PlayerChunkMapEntry mixin
 *       via {@link #recordSendLatency}): now minus the chunk's ready stamp.</li>
 * </ol>
 *
 * <p>Collector thread starts lazily from the first send tick ({@link #ensureStarted}).
 * Flag OFF (default): nothing starts, nothing logs.
 *
 * <p>// PORT-NOTE (metric 2): upstream reads {@code GlobalExecutors.prioritizedScheduler
 * .getGlobalWorkQueueTaskCounts()} from the vendored C2ME; 1.12.2 has no such queue, so the
 * buckets are logged as unavailable (zeros) instead. // PORT-NOTE (metric 3): upstream reads
 * the holder's SERVER_ACCESSIBLE_CHUNK_SENDING completion stamp; 1.12.2 PlayerChunkMapEntry
 * has no status stamp, so the entry mixin stamps the chunk ready-time itself via
 * {@link #recordReadyStamp} when providePlayerChunk first returns a populated chunk.
 */
public final class PlayerLatencyMetrics {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PlayerLatency");

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    /** Cap so a runaway second cannot grow the sample list unboundedly. */
    private static final int MAX_SAMPLES_PER_WINDOW = 65536;

    private static final Object SAMPLE_LOCK = new Object();
    private static LongArrayList sendLatencySamples = new LongArrayList();
    private static int droppedSamples = 0;

    // PORT-NOTE: 1.12.2 ready stamps, keyed by ChunkPos.asLong(x, z); written by the
    // PlayerChunkMapEntry latency mixin, consumed (and removed) at send time.
    private static final Long2LongOpenHashMap READY_STAMPS = new Long2LongOpenHashMap();

    private PlayerLatencyMetrics() {
    }

    /** Starts the 1s collector thread once; cheap checked no-op afterwards (and when OFF). */
    public static void ensureStarted() {
        if (!PlayerLatency.LATENCY_METRICS) return;
        if (STARTED.get()) return; // hot path: one volatile read per sender tick, no CAS
        if (!STARTED.compareAndSet(false, true)) return;
        final Thread thread = new Thread(PlayerLatencyMetrics::run, "superchunk-latency-metrics");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    /** Metric 1, logged by the PlayerChunkMap mixin once per second per world. */
    public static void logCollectStats(String worldName, int attempts, int misses, int pendingNow) {
        LOGGER.info("[player-latency] world={} collect: attempts={} misses={} pending={}",
                worldName, attempts, misses, pendingNow);
    }

    /** Metric 3 sample feed: {@code System.nanoTime() - chunk-ready stamp}. */
    public static void recordSendLatency(long nanos) {
        if (nanos < 0) return;
        synchronized (SAMPLE_LOCK) {
            if (sendLatencySamples.size() < MAX_SAMPLES_PER_WINDOW) {
                sendLatencySamples.add(nanos);
            } else {
                droppedSamples++;
            }
        }
    }

    /** PORT-NOTE-added (see class doc): stamp a chunk's ready time; first stamp wins. */
    public static void recordReadyStamp(long chunkPosKey, long nanos) {
        synchronized (READY_STAMPS) {
            if (!READY_STAMPS.containsKey(chunkPosKey)) {
                READY_STAMPS.put(chunkPosKey, nanos);
            }
        }
    }

    /** PORT-NOTE-added: remove and return the ready stamp for a chunk, or 0 if none. */
    public static long takeReadyStamp(long chunkPosKey) {
        synchronized (READY_STAMPS) {
            long stamp = READY_STAMPS.get(chunkPosKey);
            if (stamp != 0L) {
                READY_STAMPS.remove(chunkPosKey);
            }
            return stamp;
        }
    }

    private static void run() {
        while (true) {
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                return;
            }
            try {
                logQueueDepth();
                logSendLatency();
            } catch (Throwable t) {
                LOGGER.warn("[player-latency] metrics tick failed", t);
            }
        }
    }

    /**
     * Metric 2: global work-queue depth by priority bucket.
     * PORT-NOTE: no C2ME prioritized scheduler in 1.12.2 — buckets stay zero and the line
     * says so, rather than inventing a queue that does not exist.
     */
    private static void logQueueDepth() {
        LOGGER.info("[player-latency] queue-depth: <=17={} 18-32={} 33={} 34+={} total={} (unavailable: no chunk-system work queue in 1.12.2)",
                0, 0, 0, 0, 0);
    }

    /** Metric 3: p50/p99/max of the send-latency samples collected this second. */
    private static void logSendLatency() {
        long[] samples;
        int dropped;
        synchronized (SAMPLE_LOCK) {
            if (sendLatencySamples.isEmpty()) return;
            samples = sendLatencySamples.toLongArray();
            sendLatencySamples = new LongArrayList();
            dropped = droppedSamples;
            droppedSamples = 0;
        }
        Arrays.sort(samples);
        final long p50 = samples[(samples.length - 1) / 2];
        final long p99 = samples[Math.max(0, (int) Math.ceil(samples.length * 0.99) - 1)];
        final long max = samples[samples.length - 1];
        LOGGER.info("[player-latency] send-latency: n={} p50={}ms p99={}ms max={}ms (now - chunk-ready stamp){}",
                samples.length, formatMs(p50), formatMs(p99), formatMs(max),
                dropped > 0 ? " dropped=" + dropped : "");
    }

    private static String formatMs(long nanos) {
        return String.format(Locale.ROOT, "%.1f", nanos / 1_000_000.0);
    }
}
