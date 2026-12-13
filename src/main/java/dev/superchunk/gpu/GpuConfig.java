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
        int coalesceCap,
        int batchPipelineDepth,
        boolean asyncReadback
) {
    public static GpuConfig defaults() {
        // enabled stays false by default (GPU offload is opt-in). Since Phase 2C
        // (q-superchunk-port-0013) the production caller OverworldGpuTerrain
        // accumulates chunks up to batchLimit within batchWindowMicros and
        // dispatches one generateBatch, because a synchronous K=1 dispatch
        // measured SLOWER than vanilla (2.442 ms vs 1.710 ms per chunk, UHD 630 /
        // NEO, 2026-12-05, q-superchunk-port-0012). GPU wins only for batches of
        // >= GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS; batchLimit defaults to
        // the measured optimum GpuTerrainBatcher.OPTIMAL_BATCH_CHUNKS
        // (128 since the VK re-measurement q-superchunk-port-0237, 2026-12-13;
        // was 32 from the retired OpenCL/UHD 630 measurement).
        // Accumulating coalescing (q-superchunk-port-0074): fresh prefetch
        // positions accumulate in TerrainPrefetchPool pending until
        // coalesceThreshold (8) or coalesceDwellMs (1200) oldest-wait, then
        // one generateBatch; a synchronous server request flushes pending
        // urgently. q-0073 measured fresh1=790 vs fresh>=2=82 at radius1,
        // K median 3, B=1.323ms/chunk vs C saving 0.445ms/chunk: only
        // accumulation across provideChunk calls can reach K high-single
        // digits. coalesceCap bounds inFlight+pending admission.
        // coalesceThreshold < 2 disables coalescing (legacy immediate path).
        // Dwell default 250 -> 1200 (q-superchunk-port-0077, measured
        // q-0076/q-0077 radius1 pairs, UHD 630): dwell 250 gave K median 2
        // (dwell-trigger dominated, 380/403) and B=1.306ms/chunk; dwell 1200
        // gave K median 8 (threshold-trigger dominated, 82/147),
        // B=0.676ms/chunk, GEN 32.823s vs CPU 34.676s (-1.853s, third
        // consecutive GEN<CPU pair), urgent-single 15 -> 18 only.
        // Multi-slot pipeline (q-superchunk-port-0281, the VK adaptation of
        // upstream gpu.batchPipelineDepth / gpu.asyncReadback): batchPipelineDepth
        // is the number of independent in-flight dispatch slots in
        // VkComputeProgram (own command buffer + fence + descriptor set +
        // buffer set each); asyncReadback lets the Overworld collector issue
        // a batch into a free slot and complete the readback later, at first
        // use, instead of parking on the fence inside the dispatch call.
        // Upstream defaults depth 2 / asyncReadback true, measured on its
        // OpenCL DFC chain; the 1.12.2 VK terrain path keeps depth 1 /
        // blocking readback as the default because every 1.12.2 measurement
        // on record (q-0237, RX 6400) is the serialised shape, and the
        // mechanism is bit-identical at any depth (same kernels, per-slot
        // buffers), so raising it is a pure overlap opt-in.
        return new GpuConfig(false, FpMode.FP64, "", 128, 500, 8, 1200, 64, 1, false);
    }
}
