package dev.superchunk.config;

import dev.superchunk.SuperChunkMod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Runtime view of the {@code dist.predictiveGen} section of {@code superchunk.properties} —
 * <b>predictive chunk generation along a fast-moving player's projected path</b>.
 * Transcribed from upstream SuperChunk (1.21.1) {@code dev.superchunk.config.PredictiveGen}
 * ({@code player.predictiveGen.*} keys); values/defaults/clamps are upstream's, keys renamed
 * to the {@code dist.} prefix used by this tree's delivery features.
 *
 * <p><b>The idea.</b> Project the player's measured velocity ahead and pre-load only a narrow
 * <i>corridor</i> of chunks along the predicted path. Upstream feeds those into the notickvd
 * pipeline (FlowSched ticket + vanilla level-33 ticket).
 *
 * <p>// PORT-NOTE: 1.12.2 has no notickvd/FlowSched/NoTickSystem in this tree. The corridor
 * tickets are therefore realised as {@code ChunkProviderServer.provideChunk} loads on the
 * server thread (see PredictiveChunkLoader), and ticket retraction is a no-op (PlayerChunkMap
 * unloads out-of-range chunks itself). Corridor geometry, budgets, ref-counting and hit-rate
 * accounting are transcribed unchanged.
 *
 * <p><b>Mechanics.</b> A per-player velocity tracker (EMA of the horizontal position delta per
 * tick, measured server-side — NOT motion vectors, unreliable for fast flight) stays idle below
 * {@link #MIN_SPEED_BPS}. At/above the threshold, every {@link #RECOMPUTE_INTERVAL_TICKS} ticks
 * the corridor is (re)computed: width = min(view distance, {@link #CORRIDOR_WIDTH_CHUNKS}),
 * nearest-first, at most {@link #MAX_PREDICTED_CHUNKS} per player, under its OWN in-flight
 * budget {@link #MAX_CONCURRENT_PREDICTED_LOADS}.
 *
 * <p>// PORT-NOTE: upstream reads a static Properties snapshot once at class init.
 * SuperChunkConfig here is a record owned by SuperChunkMod and only becomes the file-backed
 * config at preInit, after mixin-plugin time. Fields are therefore volatile (not final) and
 * refreshed by {@link #refresh()} on first predictive tick (post-preInit); the mixin plugin
 * does its own early Properties read for the apply-gate. Defaults match upstream exactly.
 */
public final class PredictiveGen {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PredictiveGen");

    /** Master toggle; true (default). */
    public static volatile boolean ENABLED = true;
    /** How far ahead (seconds) the position is projected along the measured velocity. */
    public static volatile double LOOKAHEAD_SECONDS = 4.0;
    /** Hard cap on corridor chunks per player, nearest-first along the path. */
    public static volatile int MAX_PREDICTED_CHUNKS = 64;
    /** Horizontal speed (blocks/second, EMA) below which the predictor is fully idle. */
    public static volatile double MIN_SPEED_BPS = 8.0;
    /** In-flight budget for predicted loads per world (separate from urgent demand). */
    public static volatile int MAX_CONCURRENT_PREDICTED_LOADS = 8;
    /** Corridor width in chunks; effective width is min(view distance, this). */
    public static volatile int CORRIDOR_WIDTH_CHUNKS = 5;
    /** How often (ticks) corridors are recomputed / retired and departed players swept. */
    public static volatile int RECOMPUTE_INTERVAL_TICKS = 10;
    /** Hit window: predicted chunk entering real view within this many seconds is a HIT. */
    public static volatile double HIT_WINDOW_SECONDS = 10.0;
    /** 1s [predictive-gen] proof-metric log line (only while there is activity). */
    public static volatile boolean LOG_METRICS = false;

    private static volatile boolean refreshed;
    private static volatile boolean bootLineLogged;

    private PredictiveGen() {
    }

    /** Refreshes the snapshot from the live SuperChunkConfig (idempotent; call post-preInit). */
    public static void refresh() {
        if (refreshed) {
            return;
        }
        refreshed = true;
        try {
            SuperChunkConfig.DistConfig d = SuperChunkMod.config().distConfig();
            if (d == null) {
                return;
            }
            ENABLED = d.predictiveGenEnabled();
            LOOKAHEAD_SECONDS = d.lookaheadSeconds();
            MAX_PREDICTED_CHUNKS = d.maxPredictedChunks();
            MIN_SPEED_BPS = d.minSpeedBps();
            MAX_CONCURRENT_PREDICTED_LOADS = d.maxConcurrentPredictedLoads();
            CORRIDOR_WIDTH_CHUNKS = d.corridorWidthChunks();
            RECOMPUTE_INTERVAL_TICKS = d.recomputeIntervalTicks();
            HIT_WINDOW_SECONDS = d.hitWindowSeconds();
            // PORT-NOTE: upstream gates on LogQuieter.verbose(); this tree's equivalent is
            // logging.verbose.
            LOG_METRICS = d.logMetrics() && SuperChunkMod.config().loggingVerbose();
        } catch (Throwable t) {
            LOGGER.warn("[SuperChunk-PredictiveGen] Failed to read dist.predictiveGen settings - using defaults (toggle ON).", t);
        }
    }

    /**
     * Logs ONE boot line; upstream calls this from SuperChunkMixinPlugin.onLoad().
     * // PORT-NOTE: onLoad runs before preInit loads the file-backed config in this tree,
     * so the mixin calls this on its first tick instead (still exactly once, only when ON).
     */
    public static void logBootLine() {
        refresh();
        if (!ENABLED || bootLineLogged) {
            return;
        }
        bootLineLogged = true;
        LOGGER.info("[SuperChunk-PredictiveGen] dist.predictiveGen=true - fast-moving players (EMA horizontal speed >= "
                        + "{} blocks/s) get a predicted-path corridor pre-loaded: lookahead {}s, width min(viewDistance, {}) chunks, "
                        + "<= {} chunks/player nearest-first, recomputed every {} ticks. Corridor chunks load via "
                        + "ChunkProviderServer.provideChunk (1.12.2 port; upstream rides the notickvd pipeline) under a separate "
                        + "in-flight budget of {} loads/world. Tickets retract on turn/stop/disconnect/dimension change; hit window {}s; "
                        + "1s [predictive-gen] metrics {}.",
                MIN_SPEED_BPS, LOOKAHEAD_SECONDS, CORRIDOR_WIDTH_CHUNKS, MAX_PREDICTED_CHUNKS, RECOMPUTE_INTERVAL_TICKS,
                MAX_CONCURRENT_PREDICTED_LOADS, HIT_WINDOW_SECONDS, LOG_METRICS ? "enabled" : "disabled");
    }
}
