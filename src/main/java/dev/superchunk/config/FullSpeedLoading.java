package dev.superchunk.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Properties;

/**
 * Runtime view of the {@code dist.fullSpeedLoading} section of {@code superchunk.properties}
 * — the <b>"no radius shrink" / full-throttle chunk loading</b> toggle.
 *
 * <p>Transcribed from upstream 1.21.1 {@code player.fullSpeedLoading}. The problem upstream:
 * (1) vanilla {@code PlayerChunkSender} slow-ack shrink (client-reported desiredChunksPerTick
 * replaces the send budget, clamped [0.01,64], post-drain quota reset to 1), (2) C2ME notickvd
 * concurrency cap. Lifted by {@code MixinPlayerChunkMapFullSpeed} (1.12.2) and nottickvd floor
 * (no C2ME in 1.12.2 — see NOTICKVD_MAX_CONCURRENT_LOADS note).
 *
 * <p>All values are read ONCE (boot-time; no hot reload) and class init never throws.
 * Defaults with the master toggle OFF leave shipped behavior identical.
 *
 * <p>// PORT-NOTE: keys renamed {@code player.*} -> {@code dist.*} per the 1.12.2 tree's
 * convention (one {@code dist.} namespace for the whole distribution cluster); values are
 * sourced from {@link SuperChunkConfig#getSnapshot()}, the 1.12.2 properties snapshot
 * (upstream: {@code SuperChunkConfig.get()}).
 */
public final class FullSpeedLoading {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-FullSpeed");

    private static final String KEY_ENABLED = "dist.fullSpeedLoading";
    private static final String KEY_CHUNKS_PER_TICK = "dist.fullSpeedLoading.chunksPerTick";
    private static final String KEY_MAX_UNACKED = "dist.fullSpeedLoading.maxUnackedBatches";
    private static final String KEY_NOTICKVD_LOADS = "dist.fullSpeedLoading.noTickVdMaxConcurrentLoads";

    /** Master toggle; false (default) = shipped behavior unchanged. */
    public static final boolean ENABLED;

    /**
     * Pinned per-tick send budget while ON (default 64 = vanilla MAX_CHUNKS_PER_TICK upstream).
     * PORT-NOTE: in 1.12.2 there is no desiredChunksPerTick/batchQuota; this value pins the
     * 49-per-tick generate+send loop cap in PlayerChunkMap.tick (see the full-speed mixin).
     */
    public static final float CHUNKS_PER_TICK;

    /**
     * In-flight (unacknowledged) batch window while ON, raise-only over vanilla's 10 upstream.
     * PORT-NOTE: 1.12.2 has no ack window; this value pins the 81-per-tick pending-send loop
     * cap in PlayerChunkMap.tick (see the full-speed mixin).
     */
    public static final int MAX_UNACKED_BATCHES;

    /**
     * Floor for C2ME notickvd's maxConcurrentChunkLoads while ON (raise-only), clamped
     * [1, 65536]. PORT-NOTE: C2ME does not exist in the 1.12.2 tree, so nothing consumes this
     * value; it is kept so the config surface and boot line stay identical to upstream.
     */
    public static final int NOTICKVD_MAX_CONCURRENT_LOADS;

    static {
        boolean enabled = false;
        int chunksPerTick = 64;
        int maxUnacked = 10;
        int noTickVdLoads = 128;
        try {
            Properties p = SuperChunkConfig.getSnapshot();
            enabled = parseBoolean(p, KEY_ENABLED, false);
            chunksPerTick = parseIntClamped(p, KEY_CHUNKS_PER_TICK, 64, 1, 512);
            maxUnacked = parseIntClamped(p, KEY_MAX_UNACKED, 10, 1, 1000);
            noTickVdLoads = parseIntClamped(p, KEY_NOTICKVD_LOADS, 128, 1, 65536);
        } catch (Throwable t) {
            LOGGER.warn("[SuperChunk-FullSpeed] Failed to read dist.fullSpeedLoading settings — toggle stays OFF.", t);
        }
        ENABLED = enabled;
        CHUNKS_PER_TICK = chunksPerTick;
        MAX_UNACKED_BATCHES = maxUnacked;
        NOTICKVD_MAX_CONCURRENT_LOADS = noTickVdLoads;
    }

    private FullSpeedLoading() {
    }

    /** Logs ONE boot line when the toggle is ON; called from SuperChunkMixinPlugin.onLoad(). */
    public static void logBootLine() {
        if (ENABLED) {
            LOGGER.info("[SuperChunk-FullSpeed] dist.fullSpeedLoading=true — server-side chunk-loading throttles lifted: "
                            + "(1) PlayerChunkMap per-tick send budget pinned to {} chunks/tick; "
                            + "(2) unacked-batch window = {} (vanilla 10, raise-only); "
                            + "(3) C2ME notickvd maxConcurrentChunkLoads floor = {} (no C2ME in 1.12.2 — unused, see PORT-NOTE). "
                            + "Server-side only: a slow client still decodes at its own pace.",
                    CHUNKS_PER_TICK, MAX_UNACKED_BATCHES, NOTICKVD_MAX_CONCURRENT_LOADS);
        }
    }

    private static boolean parseBoolean(Properties p, String key, boolean fallback) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(v.trim());
    }

    private static int parseIntClamped(Properties p, String key, int fallback, int min, int max) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) {
            return fallback;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            LOGGER.warn("[SuperChunk-FullSpeed] {}='{}' is not an integer — using default {}.", key, v, fallback);
            return fallback;
        }
        int clamped = Math.max(min, Math.min(max, parsed));
        if (clamped != parsed) {
            LOGGER.warn("[SuperChunk-FullSpeed] {}={} out of range [{}, {}] — clamped to {}.", key, parsed, min, max, clamped);
        }
        return clamped;
    }
}
