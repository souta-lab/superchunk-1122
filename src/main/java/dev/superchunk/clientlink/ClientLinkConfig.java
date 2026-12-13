package dev.superchunk.clientlink;

import dev.superchunk.config.SuperChunkConfig;

import java.util.Properties;

/**
 * The {@code dist.clientLink} options, read once. Parse trouble falls back to defaults.
 * Transcribed from upstream {@code player.clientLink}.
 *
 * <p>// PORT-NOTE: keys renamed player.* -> dist.*; values sourced from
 * SuperChunkConfig.getSnapshot() (see FullSpeedLoading PORT-NOTE). The matching dist.*
 * keys are also record fields of the 1.12.2 SuperChunkConfig (written to the default
 * file); this class keeps upstream's static-final shape for the hook sites.
 */
public final class ClientLinkConfig {
    /** Answer clients that ask for the link. Off: request ignored, client sent to as always. */
    public static final boolean ENABLED;
    /** Most chunks per tick the server follows a linked client's request to (vanilla stops at 64). */
    public static final int MAX_CHUNKS_PER_TICK;
    /** Most chunks sent to a linked client and not acknowledged yet. */
    public static final int MAX_IN_FLIGHT_CHUNKS;
    /** Send a linked client the chunks its camera faces before the ones behind it. */
    public static final boolean CAMERA_ORDER;
    /**
     * Sending to a linked client pauses while its oldest unacknowledged batch is older than
     * this plus the shortest recent acknowledgement time (the round trip).
     */
    public static final long MAX_IN_FLIGHT_NANOS;
    /**
     * Most server-thread time per tick, all linked players together, for building chunk
     * packets past vanilla's 64. The tick's real allowance is smaller when ticks are long.
     */
    public static final double TICK_BUDGET_MILLIS;

    static {
        boolean enabled = true;
        int perTick = 256;
        int inFlight = 1024;
        boolean camera = true;
        double budgetMs = 8.0;
        int inFlightMs = 250;
        try {
            Properties p = SuperChunkConfig.getSnapshot();
            enabled = bool(p, "dist.clientLink", true);
            perTick = clamp(integer(p, "dist.clientLink.maxChunksPerTick", 256), 1, 2048);
            inFlight = clamp(integer(p, "dist.clientLink.maxInFlightChunks", 1024), 64, 16384);
            camera = bool(p, "dist.clientLink.cameraOrder", true);
            budgetMs = Math.max(0.0, Math.min(40.0, real(p, "dist.clientLink.tickBudgetMillis", 8.0)));
            inFlightMs = clamp(integer(p, "dist.clientLink.maxInFlightMillis", 250), 50, 30000);
        } catch (Throwable t) {
            // defaults
        }
        ENABLED = enabled;
        MAX_CHUNKS_PER_TICK = perTick;
        MAX_IN_FLIGHT_CHUNKS = inFlight;
        CAMERA_ORDER = camera;
        TICK_BUDGET_MILLIS = budgetMs;
        MAX_IN_FLIGHT_NANOS = inFlightMs * 1_000_000L;
    }

    private ClientLinkConfig() {
    }

    private static boolean bool(Properties p, String key, boolean fallback) {
        String v = p.getProperty(key);
        return v == null || v.isBlank() ? fallback : Boolean.parseBoolean(v.trim());
    }

    private static int integer(Properties p, String key, int fallback) {
        String v = p.getProperty(key);
        try {
            return v == null || v.isBlank() ? fallback : Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double real(Properties p, String key, double fallback) {
        String v = p.getProperty(key);
        try {
            return v == null || v.isBlank() ? fallback : Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
