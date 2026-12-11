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
    void writesDefaultFileAndReloadsIdentically(@TempDir Path tempDir) throws Exception {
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
        // q-superchunk-port-0106: generated files carry the version stamp.
        assertTrue(Files.readString(cfgFile).contains("config.version=1\n"));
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

    // q-superchunk-port-0106: pre-version files cannot distinguish the old
    // auto-generated default radius=1 from an explicit choice, so they are
    // migrated 1 -> 2 exactly once and stamped with config.version=1.

    @Test
    void migratesLegacyRadiusOnePreservingOtherLines(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        String legacy = "# my config\nworldgen.threads=3\nunknown.key=keepme\n"
                + "worldgen.prefetchRadius=1\ngpu.enabled=true\n";
        Files.writeString(cfgFile, legacy);

        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(2, cfg.prefetchRadius());
        assertEquals(3, cfg.worldgenThreads());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=1\n"));
        assertTrue(migrated.contains("# my config\n"));
        assertTrue(migrated.contains("unknown.key=keepme\n"));
        assertTrue(migrated.contains("worldgen.prefetchRadius=2\n"));
        assertTrue(migrated.contains("gpu.enabled=true\n"));

        // Idempotent: a second load does not touch the file again.
        assertEquals(2, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
        assertEquals(migrated, Files.readString(cfgFile));

        // After migration an explicit 1 sticks (version stamp protects it).
        Files.writeString(cfgFile, migrated.replace("worldgen.prefetchRadius=2",
                "worldgen.prefetchRadius=1"));
        assertEquals(1, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
    }

    @Test
    void legacyNonOldDefaultValuesOnlyGetStamped(@TempDir Path tempDir) throws Exception {
        // value written -> effective radius after load; none of these is the
        // old default 1, so only the version stamp may be added.
        String[][] cases = {
                {"worldgen.prefetchRadius=0\n", "0"},
                {"worldgen.prefetchRadius=2\n", "2"},
                {"worldgen.prefetchRadius=3\n", "3"},
                {"worldgen.prefetchRadius=999\n", "3"},
                {"worldgen.prefetchRadius=abc\n", "2"},
                {"worldgen.threads=2\n", "2"},
                {"", "2"},
        };
        for (int i = 0; i < cases.length; i++) {
            Path cfgFile = tempDir.resolve("cfg" + i + ".properties");
            Files.writeString(cfgFile, cases[i][0]);
            SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
            assertEquals(Integer.parseInt(cases[i][1]), cfg.prefetchRadius(), cases[i][0]);
            String content = Files.readString(cfgFile);
            assertTrue(content.contains("config.version=1"), content);
            if (!cases[i][0].isEmpty()) {
                assertTrue(content.contains(cases[i][0]), content);
            }
        }
    }

    @Test
    void versionedExplicitRadiusOneIsUntouched(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        String content = "config.version=1\nworldgen.prefetchRadius=1\n";
        Files.writeString(cfgFile, content);
        assertEquals(1, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
        assertEquals(content, Files.readString(cfgFile));
    }

    @Test
    void migrationHandlesSyntaxVariantsDuplicatesAndComments(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "#worldgen.prefetchRadius=1\n"
                + "worldgen.prefetchRadius=2\n"
                + "  worldgen.prefetchRadius : 01\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("#worldgen.prefetchRadius=1\n"), migrated);
        assertTrue(migrated.contains("  worldgen.prefetchRadius : 2\n"), migrated);

        // Duplicate with effective value already 2: no radius rewrite.
        Path cfgFile2 = tempDir.resolve("cfg2.properties");
        Files.writeString(cfgFile2, "worldgen.prefetchRadius=1\nworldgen.prefetchRadius=2\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(cfgFile2).prefetchRadius());
        assertTrue(Files.readString(cfgFile2).contains("worldgen.prefetchRadius=1\n"));
    }

    @Test
    void migrationPreservesCrlfAndMissingTrailingNewline(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "worldgen.threads=3\r\nworldgen.prefetchRadius=1");
        assertEquals(2, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("worldgen.threads=3\r\n"), migrated);
        assertTrue(migrated.endsWith("worldgen.prefetchRadius=2"), migrated);
        assertTrue(migrated.contains("config.version=1\n"), migrated);
    }

    @Test
    void futureAndInvalidConfigVersionHandling(@TempDir Path tempDir) throws Exception {
        Path future = tempDir.resolve("future.properties");
        String futureContent = "config.version=2\nworldgen.prefetchRadius=1\n";
        Files.writeString(future, futureContent);
        assertEquals(1, SuperChunkConfig.loadOrCreate(future).prefetchRadius());
        assertEquals(futureContent, Files.readString(future));

        Path invalid = tempDir.resolve("invalid.properties");
        Files.writeString(invalid, "config.version=abc\nworldgen.prefetchRadius=1\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(invalid).prefetchRadius());
        String migrated = Files.readString(invalid);
        assertTrue(migrated.contains("config.version=1\n"), migrated);
        assertFalse(migrated.contains("abc"), migrated);
        // Stamp is effective: next load is a no-op.
        assertEquals(2, SuperChunkConfig.loadOrCreate(invalid).prefetchRadius());
        assertEquals(migrated, Files.readString(invalid));
    }

    @Test
    void fromPropertiesDoesNotMigrate() {
        Properties props = new Properties();
        props.setProperty("worldgen.prefetchRadius", "1");
        assertEquals(1, SuperChunkConfig.fromProperties(props).prefetchRadius());
    }

    @Test
    void malformedUnicodeEscapeFallsBackToDefaults(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "gpu.deviceFilter=\\u12\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(SuperChunkConfig.defaults().prefetchRadius(), cfg.prefetchRadius());
    }
}
