package dev.superchunk.gpu;

/**
 * GPU offload configuration for SuperChunk 1.12.2.
 */
public record GpuConfig(
        boolean enabled,
        FpMode desiredFp,
        String deviceFilter,
        int batchLimit,
        int batchWindowMicros
) {
    public static GpuConfig defaults() {
        return new GpuConfig(false, FpMode.FP64, "", 32, 500);
    }
}
