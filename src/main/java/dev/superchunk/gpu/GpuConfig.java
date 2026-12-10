package dev.superchunk.gpu;

/**
 * GPU offload configuration for SuperChunk 1.12.2.
 */
public record GpuConfig(
        boolean enabled,
        FpMode desiredFp,
        String deviceFilter,
        int batchLimit,
        int batchWindowMicros,
        int coalesceThreshold,
        int coalesceDwellMs,
        int coalesceCap
) {
    public static GpuConfig defaults() {
        // enabled stays false by default (GPU offload is opt-in). Since Phase 2C
        // (q-superchunk-port-0013) the production caller OverworldGpuTerrain
        // accumulates chunks up to batchLimit within batchWindowMicros and
        // dispatches one generateBatch, because a synchronous K=1 dispatch
        // measured SLOWER than vanilla (2.442 ms vs 1.710 ms per chunk, UHD 630 /
        // NEO, 2026-12-05, q-superchunk-port-0012). GPU wins only for batches of
        // >= GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS; batchLimit defaults to
        // the measured optimum GpuTerrainBatcher.OPTIMAL_BATCH_CHUNKS (32).
        // Accumulating coalescing (q-superchunk-port-0074): fresh prefetch
        // positions accumulate in TerrainPrefetchPool pending until
        // coalesceThreshold (8) or coalesceDwellMs (250) oldest-wait, then
        // one generateBatch; a synchronous server request flushes pending
        // urgently. q-0073 measured fresh1=790 vs fresh>=2=82 at radius1,
        // K median 3, B=1.323ms/chunk vs C saving 0.445ms/chunk: only
        // accumulation across provideChunk calls can reach K high-single
        // digits. coalesceCap bounds inFlight+pending admission.
        // coalesceThreshold < 2 disables coalescing (legacy immediate path).
        return new GpuConfig(false, FpMode.FP64, "", 32, 500, 8, 250, 64);
    }
}
