package dev.superchunk.gpu;

/**
 * Enumerated OpenCL GPU device and capabilities required by SuperChunk 1.12.2.
 *
 * <p>Ported from upstream SuperChunk ({@code dev.superchunk.gpu.OpenCLDevice}).
 */
public record OpenCLDevice(
        long platform,
        long device,
        String name,
        String vendor,
        String openclVersion,
        String driverVersion,
        int maxComputeUnits,
        long globalMemBytes,
        boolean fp64,
        boolean crDivideFp32,
        boolean nvCompilerOptions
) {
    public String describe() {
        return String.format(
                "%s [%s] | %s (driver %s) | CU=%d | mem=%.1f GiB | fp64=%s | crDivideFp32=%s | nvOpt=%s",
                name,
                vendor,
                openclVersion,
                driverVersion,
                maxComputeUnits,
                globalMemBytes / (1024.0 * 1024.0 * 1024.0),
                fp64,
                crDivideFp32,
                nvCompilerOptions
        );
    }
}
