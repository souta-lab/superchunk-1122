package dev.superchunk.config;

import dev.superchunk.gpu.FpMode;
import dev.superchunk.gpu.GpuConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Unified configuration for SuperChunk 1.12.2 ({@code config/superchunk.properties}).
 */
public record SuperChunkConfig(
        boolean loggingVerbose,
        int worldgenThreads,
        boolean fastChunkBuilder,
        boolean fastNoise,
        boolean threadLocalIntCache,
        boolean asyncChunkIo,
        boolean prefetchEnabled,
        int prefetchRadius,
        GpuConfig gpuConfig
) {
    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Config");

    public static SuperChunkConfig defaults() {
        return new SuperChunkConfig(
                false,
                defaultWorkerCount(),
                true,
                true,
                true,
                true,
                true,
                // q-superchunk-port-0104: radius 1 -> 2 flip. q-0102 pair (ring-scan
                // memo in): urgent+undiscovered 35 -> 21, GEN unchanged, ring total
                // 356,800; cost resident 127 -> 254, wasteEvict 0 -> 18.
                2,
                GpuConfig.defaults()
        );
    }

    public static int defaultWorkerCount() {
        int cpus = Runtime.getRuntime().availableProcessors();
        return Math.max(1, Math.min(8, cpus - 1));
    }

    public static SuperChunkConfig loadOrCreate(Path path) {
        Properties props = new Properties();
        if (Files.exists(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                props.load(in);
            } catch (IOException e) {
                LOGGER.warn("Failed to read {}; using defaults: {}", path, e.getMessage());
                return defaults();
            }
            return fromProperties(props);
        }

        SuperChunkConfig cfg = defaults();
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            writeDefaultFile(path, cfg);
        } catch (IOException e) {
            LOGGER.warn("Failed to write default config {}: {}", path, e.getMessage());
        }
        return cfg;
    }

    public static SuperChunkConfig fromProperties(Properties props) {
        SuperChunkConfig def = defaults();
        boolean verbose = parseBool(props, "logging.verbose", def.loggingVerbose());
        int threads = parseInt(props, "worldgen.threads", def.worldgenThreads(), 1, 64);
        boolean fastChunkBuilder = parseBool(props, "worldgen.fastChunkBuilder", def.fastChunkBuilder());
        boolean fastNoise = parseBool(props, "worldgen.fastNoise", def.fastNoise());
        boolean tlIntCache = parseBool(props, "worldgen.threadLocalIntCache", def.threadLocalIntCache());
        boolean asyncChunkIo = parseBool(props, "chunkio.async", def.asyncChunkIo());
        boolean prefetchEnabled = parseBool(props, "worldgen.prefetch", def.prefetchEnabled());
        int prefetchRadius = parseInt(props, "worldgen.prefetchRadius", def.prefetchRadius(), 0, 3);

        boolean gpuEnabled = parseBool(props, "gpu.enabled", def.gpuConfig().enabled());
        FpMode desiredFp = FpMode.parse(props.getProperty("gpu.desiredFp"), def.gpuConfig().desiredFp());
        String deviceFilter = props.getProperty("gpu.deviceFilter", def.gpuConfig().deviceFilter()).trim();
        int batchLimit = parseInt(props, "gpu.batchLimit", def.gpuConfig().batchLimit(), 1, 128);
        int batchWindowMicros = parseInt(props, "gpu.batchWindowMicros", def.gpuConfig().batchWindowMicros(), 0, 50_000);
        int coalesceThreshold = parseInt(props, "gpu.coalesceThreshold", def.gpuConfig().coalesceThreshold(), 0, 128);
        int coalesceDwellMs = parseInt(props, "gpu.coalesceDwellMs", def.gpuConfig().coalesceDwellMs(), 0, 10_000);
        int coalesceCap = parseInt(props, "gpu.coalesceCap", def.gpuConfig().coalesceCap(), 1, 1024);

        GpuConfig gpu = new GpuConfig(gpuEnabled, desiredFp, deviceFilter, batchLimit, batchWindowMicros,
                coalesceThreshold, coalesceDwellMs, coalesceCap);
        return new SuperChunkConfig(verbose, threads, fastChunkBuilder, fastNoise, tlIntCache, asyncChunkIo,
                prefetchEnabled, prefetchRadius, gpu);
    }

    public static void writeDefaultFile(Path path, SuperChunkConfig cfg) throws IOException {
        String content = """
                # SuperChunk 1.12.2 (Cleanroom) configuration
                # Delete this file to regenerate defaults.

                # Logging
                logging.verbose=%s

                # CPU worldgen & async IO
                worldgen.threads=%d
                worldgen.fastChunkBuilder=%s
                worldgen.fastNoise=%s
                worldgen.threadLocalIntCache=%s
                chunkio.async=%s
                worldgen.prefetch=%s
                # Prefetch ring radius (0-3). Default 2 since q-superchunk-port-0104;
                # existing config files keep their written value.
                worldgen.prefetchRadius=%d

                # OpenCL GPU terrain offload (opt-in; falls back to CPU if unavailable)
                gpu.enabled=%s
                gpu.desiredFp=%s
                gpu.deviceFilter=%s
                gpu.batchLimit=%d
                gpu.batchWindowMicros=%d
                gpu.coalesceThreshold=%d
                gpu.coalesceDwellMs=%d
                gpu.coalesceCap=%d
                """.formatted(
                cfg.loggingVerbose(),
                cfg.worldgenThreads(),
                cfg.fastChunkBuilder(),
                cfg.fastNoise(),
                cfg.threadLocalIntCache(),
                cfg.asyncChunkIo(),
                cfg.prefetchEnabled(),
                cfg.prefetchRadius(),
                cfg.gpuConfig().enabled(),
                cfg.gpuConfig().desiredFp().token(),
                cfg.gpuConfig().deviceFilter(),
                cfg.gpuConfig().batchLimit(),
                cfg.gpuConfig().batchWindowMicros(),
                cfg.gpuConfig().coalesceThreshold(),
                cfg.gpuConfig().coalesceDwellMs(),
                cfg.gpuConfig().coalesceCap()
        );
        try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            out.write(content);
        }
    }

    private static boolean parseBool(Properties props, String key, boolean def) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return def;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    private static int parseInt(Properties props, String key, int def, int min, int max) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return def;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }
}
