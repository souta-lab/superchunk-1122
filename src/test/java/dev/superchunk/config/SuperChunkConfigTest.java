package dev.superchunk.config;

import dev.superchunk.gpu.FpMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class SuperChunkConfigTest {

    @Test
    void writesDefaultFileAndReloadsIdentically(@TempDir Path tempDir) {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        SuperChunkConfig created = SuperChunkConfig.loadOrCreate(cfgFile);
        assertTrue(Files.exists(cfgFile));

        SuperChunkConfig reloaded = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(created, reloaded);
        assertFalse(reloaded.gpuConfig().enabled());
        assertEquals(FpMode.FP64, reloaded.gpuConfig().desiredFp());
        // q-superchunk-port-0077: dwell default 250 -> 1200 (measured).
        assertEquals(8, reloaded.gpuConfig().coalesceThreshold());
        assertEquals(1200, reloaded.gpuConfig().coalesceDwellMs());
        // q-superchunk-port-0104: prefetchRadius default 1 -> 2 (q-0102 pair).
        assertEquals(2, reloaded.prefetchRadius());
    }

    @Test
    void parsesOverridesAndClampsBounds() {
        Properties props = new Properties();
        props.setProperty("logging.verbose", "true");
        props.setProperty("worldgen.threads", "999");
        props.setProperty("gpu.enabled", "true");
        props.setProperty("gpu.desiredFp", "auto");
        props.setProperty("gpu.deviceFilter", "RTX 3070");
        props.setProperty("gpu.batchLimit", "0");

        SuperChunkConfig cfg = SuperChunkConfig.fromProperties(props);
        assertTrue(cfg.loggingVerbose());
        assertEquals(64, cfg.worldgenThreads());
        assertTrue(cfg.gpuConfig().enabled());
        assertEquals(FpMode.AUTO, cfg.gpuConfig().desiredFp());
        assertEquals("RTX 3070", cfg.gpuConfig().deviceFilter());
        assertEquals(1, cfg.gpuConfig().batchLimit());
    }
}
