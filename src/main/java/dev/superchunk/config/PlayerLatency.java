package dev.superchunk.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Properties;

/**
 * Runtime view of the {@code dist.latency*} keys of {@code superchunk.properties} — the
 * <b>player chunk-arrival latency</b> fixes and their proof metrics. Transcribed from
 * upstream 1.21.1 {@code player.sendAtChunkSending} / {@code player.priorityBias} /
 * {@code player.latencyMetrics}.
 *
 * <p>Upstream P1 ({@code sendAtChunkSending}) fixed a port defect where chunks only became
 * client-sendable at BLOCK_TICKING instead of SERVER_ACCESSIBLE_CHUNK_SENDING; P2
 * ({@code priorityBias}) reordered chunk-system tasks into a player-proximity priority band.
 *
 * <p>// PORT-NOTE: neither concept has a counterpart in 1.12.2 — there is no ChunkHolder
 * status ladder (PlayerChunkMapEntry sends as soon as the chunk is populated) and no
 * C2ME chunk-system work queue to bias. Both flags are therefore kept on the config
 * surface with identical names/defaults-semantics but pinned OFF in effect: the fields
 * below parse the dist.* keys, yet SEND_AT_CHUNK_SENDING/PRIORITY_BIAS are forced false
 * because no hook site exists for them in this tree. Only LATENCY_METRICS (log-only
 * proof metrics, adapted to PlayerChunkMap/PlayerChunkMapEntry) is live. Keys renamed
 * player.* -> dist.*; values sourced from SuperChunkConfig.getSnapshot() (see
 * FullSpeedLoading PORT-NOTE).
 *
 * <p>All values read ONCE; class init never throws.
 */
public final class PlayerLatency {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PlayerLatency");

    private static final String KEY_SEND_AT_CHUNK_SENDING = "dist.playerLatency.sendAtChunkSending";
    private static final String KEY_PRIORITY_BIAS = "dist.playerLatency.priorityBias";
    private static final String KEY_LATENCY_METRICS = "dist.latencyMetrics";

    /** P1 upstream; PORT-NOTE: no chunk-status ladder in 1.12.2 — always false here. */
    public static final boolean SEND_AT_CHUNK_SENDING;

    /** P2 upstream; PORT-NOTE: no chunk-system work queue in 1.12.2 — always false here. */
    public static final boolean PRIORITY_BIAS;

    /** Proof metrics: 1s [player-latency] log lines (collect-miss, queue-depth, send-latency). */
    public static final boolean LATENCY_METRICS;

    static {
        boolean sendAtChunkSending = true; // upstream default ON (the port-defect fix)
        boolean priorityBias = false;
        boolean latencyMetrics = false;
        try {
            Properties p = SuperChunkConfig.getSnapshot();
            sendAtChunkSending = parseBoolean(p, KEY_SEND_AT_CHUNK_SENDING, true);
            priorityBias = parseBoolean(p, KEY_PRIORITY_BIAS, false);
            latencyMetrics = parseBoolean(p, KEY_LATENCY_METRICS, false);
        } catch (Throwable t) {
            LOGGER.warn("[SuperChunk-PlayerLatency] Failed to read player latency settings — using defaults "
                    + "(sendAtChunkSending on, others off).", t);
        }
        // PORT-NOTE: forced off — no 1.12.2 hook site exists for either flag (see class doc).
        SEND_AT_CHUNK_SENDING = false;
        PRIORITY_BIAS = false;
        // PORT-NOTE: upstream gates on dev.superchunk.diag.LogQuieter.verbose(); the 1.12.2
        // tree has no LogQuieter, so the logging.verbose config key takes its place.
        boolean verbose = false;
        try {
            verbose = Boolean.parseBoolean(SuperChunkConfig.getSnapshot().getProperty("logging.verbose", "false").trim());
        } catch (Throwable ignored) {
        }
        LATENCY_METRICS = latencyMetrics && verbose; // metrics are log-only
    }

    private PlayerLatency() {
    }

    /**
     * Logs ONE boot line per enabled flag; called from SuperChunkMixinPlugin.onLoad()
     * right after FullSpeedLoading.logBootLine().
     */
    public static void logBootLine() {
        if (SEND_AT_CHUNK_SENDING) {
            LOGGER.info("[SuperChunk-PlayerLatency] dist.playerLatency.sendAtChunkSending=true — (PORT-NOTE: no-op in 1.12.2, no chunk-status ladder).");
        }
        if (PRIORITY_BIAS) {
            LOGGER.info("[SuperChunk-PlayerLatency] dist.playerLatency.priorityBias=true — (PORT-NOTE: no-op in 1.12.2, no chunk-system work queue).");
        }
        if (LATENCY_METRICS) {
            LOGGER.info("[SuperChunk-PlayerLatency] dist.latencyMetrics=true — 1s [player-latency] lines: per-world "
                    + "collect-miss counter, global work-queue depth buckets {<=17, 18-32, 33, 34+} (PORT-NOTE: no C2ME "
                    + "queue in 1.12.2, logged as unavailable), and send-latency p50/p99 (now - chunk-ready stamp).");
        }
    }

    private static boolean parseBoolean(Properties p, String key, boolean fallback) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(v.trim());
    }
}
