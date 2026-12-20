package dev.superchunk.config;

import dev.superchunk.gpu.FpMode;
import dev.superchunk.gpu.GpuConfig;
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
        // q-superchunk-port-0108: threads is written as auto, not a frozen number.
        assertTrue(Files.readString(cfgFile).contains("worldgen.threads=auto\n"));
        assertTrue(Files.readString(cfgFile).contains("config.version=3\n"));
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

    // q-superchunk-port-0568: chunkio.saveGuardStrict (save guard strict
    // form, ported from the feat/sc-phase1a447-1220 lineage) defaults off
    // and parses as a plain boolean override.
    @Test
    void saveGuardStrictDefaultsOffAndParses() {
        assertFalse(SuperChunkConfig.defaults().saveGuardStrict());
        assertFalse(SuperChunkConfig.fromProperties(new Properties()).saveGuardStrict());

        Properties props = new Properties();
        props.setProperty("chunkio.saveGuardStrict", "true");
        assertTrue(SuperChunkConfig.fromProperties(props).saveGuardStrict());
    }

    // q-superchunk-port-0106: pre-version files cannot distinguish the old
    // auto-generated default radius=1 from an explicit choice, so they are
    // migrated 1 -> 2 exactly once and stamped (config.version=3 since
    // q-superchunk-port-0108 added the threads step below).

    @Test
    void migratesLegacyRadiusOnePreservingOtherLines(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        String legacy = "# my config\nworldgen.threads=64\nunknown.key=keepme\n"
                + "worldgen.prefetchRadius=1\ngpu.enabled=true\n";
        Files.writeString(cfgFile, legacy);

        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(2, cfg.prefetchRadius());
        assertEquals(64, cfg.worldgenThreads());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=3\n"));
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
                {"worldgen.threads=64\n", "2"},
                {"", "2"},
        };
        for (int i = 0; i < cases.length; i++) {
            Path cfgFile = tempDir.resolve("cfg" + i + ".properties");
            Files.writeString(cfgFile, cases[i][0]);
            SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
            assertEquals(Integer.parseInt(cases[i][1]), cfg.prefetchRadius(), cases[i][0]);
            String content = Files.readString(cfgFile);
            assertTrue(content.contains("config.version=3"), content);
            if (!cases[i][0].isEmpty()) {
                assertTrue(content.contains(cases[i][0]), content);
            }
        }
    }

    @Test
    void versionedExplicitRadiusOneIsUntouched(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        String content = "config.version=3\nworldgen.prefetchRadius=1\n";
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
        Files.writeString(cfgFile, "worldgen.threads=64\r\nworldgen.prefetchRadius=1");
        assertEquals(2, SuperChunkConfig.loadOrCreate(cfgFile).prefetchRadius());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("worldgen.threads=64\r\n"), migrated);
        assertTrue(migrated.endsWith("worldgen.prefetchRadius=2"), migrated);
        // Prepended stamp matches the file's CRLF terminator (q-superchunk-port-0122).
        assertTrue(migrated.startsWith("config.version=3\r\n"), migrated);
    }

    @Test
    void futureAndInvalidConfigVersionHandling(@TempDir Path tempDir) throws Exception {
        Path future = tempDir.resolve("future.properties");
        String futureContent = "config.version=4\nworldgen.prefetchRadius=1\ngpu.coalesceDwellMs=250\n";
        Files.writeString(future, futureContent);
        assertEquals(1, SuperChunkConfig.loadOrCreate(future).prefetchRadius());
        assertEquals(futureContent, Files.readString(future));

        Path invalid = tempDir.resolve("invalid.properties");
        Files.writeString(invalid, "config.version=abc\nworldgen.prefetchRadius=1\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(invalid).prefetchRadius());
        String migrated = Files.readString(invalid);
        assertTrue(migrated.contains("config.version=3\n"), migrated);
        assertFalse(migrated.contains("abc"), migrated);
        // Stamp is effective: next load is a no-op.
        assertEquals(2, SuperChunkConfig.loadOrCreate(invalid).prefetchRadius());
        assertEquals(migrated, Files.readString(invalid));
    }

    // q-superchunk-port-0107: dwell default flipped 250 -> 1200 (q-0077)
    // before versioning existed, so files generated in that window (including
    // ones already stamped version 1 with 250 kept) get a one-time v2 step.

    @Test
    void migratesLegacyRadiusAndDwellTogether(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "#gpu.coalesceDwellMs=250\n"
                + "worldgen.prefetchRadius=1\ngpu.coalesceDwellMs=250\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(2, cfg.prefetchRadius());
        assertEquals(1200, cfg.gpuConfig().coalesceDwellMs());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=3\n"), migrated);
        assertTrue(migrated.contains("#gpu.coalesceDwellMs=250\n"), migrated);
        assertTrue(migrated.contains("gpu.coalesceDwellMs=1200\n"), migrated);

        // After migration an explicit 250 sticks (version stamp protects it).
        Files.writeString(cfgFile, migrated.replace("gpu.coalesceDwellMs=1200",
                "gpu.coalesceDwellMs=250"));
        assertEquals(250, SuperChunkConfig.loadOrCreate(cfgFile).gpuConfig().coalesceDwellMs());
    }

    @Test
    void version1DwellMigratesButRadiusUntouched(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "config.version=1\nworldgen.prefetchRadius=1\n"
                + "gpu.coalesceDwellMs : 0250\ngpu.coalesceDwellMs=250\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        // Radius step already ran at v1: explicit 1 is respected now.
        assertEquals(1, cfg.prefetchRadius());
        assertEquals(1200, cfg.gpuConfig().coalesceDwellMs());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=3\n"), migrated);
        assertTrue(migrated.contains("worldgen.prefetchRadius=1\n"), migrated);
        assertFalse(migrated.contains("250"), migrated);
    }

    @Test
    void version1NonOldDwellValuesOnlyGetStamped(@TempDir Path tempDir) throws Exception {
        String[][] cases = {
                {"gpu.coalesceDwellMs=0\n", "0"},
                {"gpu.coalesceDwellMs=1200\n", "1200"},
                {"gpu.coalesceDwellMs=99999\n", "10000"},
                {"gpu.coalesceDwellMs=abc\n", "1200"},
                {"worldgen.threads=64\n", "1200"},
        };
        for (int i = 0; i < cases.length; i++) {
            Path cfgFile = tempDir.resolve("cfg" + i + ".properties");
            Files.writeString(cfgFile, "config.version=1\n" + cases[i][0]);
            SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
            assertEquals(Integer.parseInt(cases[i][1]), cfg.gpuConfig().coalesceDwellMs(), cases[i][0]);
            String content = Files.readString(cfgFile);
            assertTrue(content.contains("config.version=3\n"), content);
            assertTrue(content.contains(cases[i][0]), content);
        }
    }

    @Test
    void version3ExplicitDwell250IsUntouched(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        String content = "config.version=3\ngpu.coalesceDwellMs=250\n";
        Files.writeString(cfgFile, content);
        assertEquals(250, SuperChunkConfig.loadOrCreate(cfgFile).gpuConfig().coalesceDwellMs());
        assertEquals(content, Files.readString(cfgFile));
    }

    // q-superchunk-port-0108: worldgen.threads default is dynamic, so it is
    // written as "auto" instead of freezing the generating machine's CPU
    // count; version < 3 files whose written number equals the current
    // dynamic default are converted to auto once (effect-preserving).

    @Test
    void threadsAutoParsesToDynamicDefault() {
        for (String token : new String[]{"auto", "AUTO", " Auto "}) {
            Properties props = new Properties();
            props.setProperty("worldgen.threads", token);
            assertEquals(SuperChunkConfig.defaultWorkerCount(),
                    SuperChunkConfig.fromProperties(props).worldgenThreads(), token);
        }
        Properties pinned = new Properties();
        pinned.setProperty("worldgen.threads", "64");
        assertEquals(64, SuperChunkConfig.fromProperties(pinned).worldgenThreads());
    }

    @Test
    void version2ThreadsEqualToDefaultMigratesToAuto(@TempDir Path tempDir) throws Exception {
        int def = SuperChunkConfig.defaultWorkerCount();
        Path cfgFile = tempDir.resolve("superchunk.properties");
        // Radius/dwell steps already ran by v2: 1 / 250 must not re-migrate.
        Files.writeString(cfgFile, "config.version=2\nworldgen.prefetchRadius=1\n"
                + "gpu.coalesceDwellMs=250\n#worldgen.threads=" + def + "\n"
                + "worldgen.threads=64\n  worldgen.threads : 0" + def + "\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(def, cfg.worldgenThreads());
        assertEquals(1, cfg.prefetchRadius());
        assertEquals(250, cfg.gpuConfig().coalesceDwellMs());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=3\n"), migrated);
        assertTrue(migrated.contains("#worldgen.threads=" + def + "\n"), migrated);
        assertTrue(migrated.contains("worldgen.threads=auto\n"), migrated);
        assertTrue(migrated.contains("  worldgen.threads : auto\n"), migrated);
        assertFalse(migrated.contains("worldgen.threads=64"), migrated);

        // After migration an explicit number equal to the default is a pin.
        String pinned = migrated.replace("worldgen.threads=auto", "worldgen.threads=" + def);
        Files.writeString(cfgFile, pinned);
        assertEquals(def, SuperChunkConfig.loadOrCreate(cfgFile).worldgenThreads());
        assertEquals(pinned, Files.readString(cfgFile));
    }

    @Test
    void version2ThreadsNotDefaultOnlyGetsStampedAndNonDefaultCfgWritesPin(@TempDir Path tempDir)
            throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "config.version=2\nworldgen.threads=64\n");
        assertEquals(64, SuperChunkConfig.loadOrCreate(cfgFile).worldgenThreads());
        String migrated = Files.readString(cfgFile);
        assertTrue(migrated.contains("config.version=3\n"), migrated);
        assertTrue(migrated.contains("worldgen.threads=64\n"), migrated);

        // writeDefaultFile with a non-default cfg keeps the explicit pin.
        Path pinFile = tempDir.resolve("pin.properties");
        SuperChunkConfig pinCfg = new SuperChunkConfig(false, 64, true, true, true, true, true, true, true, 2,
                true, true, true,
                GpuConfig.defaults(),
                SuperChunkConfig.DistConfig.defaults(),
                false, 64, 10,
                false,
                true, 256, 1024, 250, true, 8.0,
                true, 8, true, true, false, 48,
                true, 64, true, true, true, true, true, false, true);
        SuperChunkConfig.writeDefaultFile(pinFile, pinCfg);
        String written = Files.readString(pinFile);
        assertTrue(written.contains("worldgen.threads=64\n"), written);
        assertEquals(64, SuperChunkConfig.loadOrCreate(pinFile).worldgenThreads());
    }

    @Test
    void fromPropertiesDoesNotMigrate() {
        Properties props = new Properties();
        props.setProperty("worldgen.prefetchRadius", "1");
        props.setProperty("gpu.coalesceDwellMs", "250");
        SuperChunkConfig cfg = SuperChunkConfig.fromProperties(props);
        assertEquals(1, cfg.prefetchRadius());
        assertEquals(250, cfg.gpuConfig().coalesceDwellMs());
    }

    @Test
    void continuationLogicalLinesMigrateAndStampEffectively(@TempDir Path tempDir) throws Exception {
        // q-superchunk-port-0123: a version line swallowed by a continuation
        // is not a stamp; the prepended stamp must take effect so a later
        // explicit radius=1 sticks instead of re-migrating forever.
        Path swallowed = tempDir.resolve("swallowed.properties");
        Files.writeString(swallowed, "unknown.key=foo\\\nconfig.version=0\n"
                + "worldgen.prefetchRadius=1\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(swallowed).prefetchRadius());
        String migrated = Files.readString(swallowed);
        assertTrue(migrated.startsWith("config.version=3\n"), migrated);
        assertTrue(migrated.contains("unknown.key=foo\\\nconfig.version=0\n"), migrated);
        Files.writeString(swallowed, migrated.replace("worldgen.prefetchRadius=2",
                "worldgen.prefetchRadius=1"));
        assertEquals(1, SuperChunkConfig.loadOrCreate(swallowed).prefetchRadius());

        // Value and key split across a continuation collapse with no orphan
        // fragment line left behind.
        Path split = tempDir.resolve("split.properties");
        Files.writeString(split, "config.ver\\\nsion=0\nworldgen.prefetchRadius=\\\n1\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(split).prefetchRadius());
        assertEquals("config.version=3\nworldgen.prefetchRadius=2\n", Files.readString(split));
    }

    @Test
    void escapedKeysMigrateAndStampEffectively(@TempDir Path tempDir) throws Exception {
        // q-superchunk-port-0124: Properties decodes escapes in keys, so
        // config\.version and \\u0063onfig.version name config.version. The
        // stamp must rewrite those lines instead of prepending a stamp the
        // escaped line then overrides last-wins (re-migrating forever).
        Path escapedVersion = tempDir.resolve("escaped-version.properties");
        Files.writeString(escapedVersion, "config\\.version=0\nworldgen.prefetchRadius=1\n");
        assertEquals(2, SuperChunkConfig.loadOrCreate(escapedVersion).prefetchRadius());
        String migrated = Files.readString(escapedVersion);
        assertEquals("config.version=3\nworldgen.prefetchRadius=2\n", migrated);
        Files.writeString(escapedVersion, migrated.replace("worldgen.prefetchRadius=2",
                "worldgen.prefetchRadius=1"));
        assertEquals(1, SuperChunkConfig.loadOrCreate(escapedVersion).prefetchRadius());

        // Escaped migration-target keys migrate with their spelling kept;
        // an escaped separator is part of the key and names nothing.
        Path escapedTargets = tempDir.resolve("escaped-targets.properties");
        Files.writeString(escapedTargets, "\\u0063onfig.version=0\n"
                + "worldgen\\.prefetchRadius=1\ngpu\\.coalesceDwellMs=250\n"
                + "config.version\\=0\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(escapedTargets);
        assertEquals(2, cfg.prefetchRadius());
        assertEquals(1200, cfg.gpuConfig().coalesceDwellMs());
        assertEquals("config.version=3\nworldgen\\.prefetchRadius=2\n"
                + "gpu\\.coalesceDwellMs=1200\nconfig.version\\=0\n",
                Files.readString(escapedTargets));
    }

    @Test
    void bomAndEscapedWhitespaceValuesAreRespected(@TempDir Path tempDir) throws Exception {
        // q-superchunk-port-0125: an editor-saved UTF-8 BOM must not turn
        // the first key into a different key. A stamped file keeps its
        // explicit old-default values and is left byte-identical.
        Path bomStamped = tempDir.resolve("bom-stamped.properties");
        byte[] bomBody = "config.version=3\nworldgen.prefetchRadius=1\ngpu.coalesceDwellMs=250\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] bomFile = new byte[bomBody.length + 3];
        bomFile[0] = (byte) 0xEF;
        bomFile[1] = (byte) 0xBB;
        bomFile[2] = (byte) 0xBF;
        System.arraycopy(bomBody, 0, bomFile, 3, bomBody.length);
        Files.write(bomStamped, bomFile);
        SuperChunkConfig stamped = SuperChunkConfig.loadOrCreate(bomStamped);
        assertEquals(1, stamped.prefetchRadius());
        assertEquals(250, stamped.gpuConfig().coalesceDwellMs());
        assertArrayEquals(bomFile, Files.readAllBytes(bomStamped));

        // A BOM legacy file migrates its first line like any other line;
        // the rewrite drops the BOM.
        Path bomLegacy = tempDir.resolve("bom-legacy.properties");
        byte[] legacyBody = "worldgen.prefetchRadius=1\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] legacyFile = new byte[legacyBody.length + 3];
        System.arraycopy(bomFile, 0, legacyFile, 0, 3);
        System.arraycopy(legacyBody, 0, legacyFile, 3, legacyBody.length);
        Files.write(bomLegacy, legacyFile);
        assertEquals(2, SuperChunkConfig.loadOrCreate(bomLegacy).prefetchRadius());
        assertEquals("config.version=3\nworldgen.prefetchRadius=2\n", Files.readString(bomLegacy));

        // An escaped blank at the value head is part of the value token:
        // radius=\ 1 decodes to " 1" and migrates without a " 1" residue.
        Path escapedBlank = tempDir.resolve("escaped-blank.properties");
        Files.writeString(escapedBlank, "worldgen.prefetchRadius=\\ 1\ngpu.coalesceDwellMs=\\\t250\n");
        SuperChunkConfig migrated = SuperChunkConfig.loadOrCreate(escapedBlank);
        assertEquals(2, migrated.prefetchRadius());
        assertEquals(1200, migrated.gpuConfig().coalesceDwellMs());
        assertEquals("config.version=3\nworldgen.prefetchRadius=2\ngpu.coalesceDwellMs=1200\n",
                Files.readString(escapedBlank));
    }

    @Test
    void compositeBomCrlfContinuationEscapedKeysMigrateAndCrStampMatches(@TempDir Path tempDir) throws Exception {
        // q-superchunk-port-0128: BOM + CRLF + escaped keys + continuation-split
        // value + escaped-blank value migrate together; the rewrite drops the
        // BOM and keeps CRLF, and a second load is byte-stable.
        Path composite = tempDir.resolve("composite.properties");
        byte[] body = ("config\\.version=0\r\n"
                + "worldgen\\.prefetchRadius=\\\r\n  1\r\n"
                + "gpu.coalesceDwellMs=\\ 250\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] file = new byte[body.length + 3];
        file[0] = (byte) 0xEF;
        file[1] = (byte) 0xBB;
        file[2] = (byte) 0xBF;
        System.arraycopy(body, 0, file, 3, body.length);
        Files.write(composite, file);
        SuperChunkConfig migrated = SuperChunkConfig.loadOrCreate(composite);
        assertEquals(2, migrated.prefetchRadius());
        assertEquals(1200, migrated.gpuConfig().coalesceDwellMs());
        String expected = "config.version=3\r\nworldgen\\.prefetchRadius=2\r\n"
                + "gpu.coalesceDwellMs=1200\r\n";
        assertEquals(expected, Files.readString(composite));
        assertEquals(migrated, SuperChunkConfig.loadOrCreate(composite));
        assertEquals(expected, Files.readString(composite));

        // A CR-only file gets a CR stamp line, not a lone LF one.
        Path crOnly = tempDir.resolve("cr-only.properties");
        Files.writeString(crOnly, "worldgen.prefetchRadius=1\rgpu.coalesceDwellMs=250\r");
        assertEquals(2, SuperChunkConfig.loadOrCreate(crOnly).prefetchRadius());
        assertEquals("config.version=3\rworldgen.prefetchRadius=2\rgpu.coalesceDwellMs=1200\r",
                Files.readString(crOnly));
    }

    @Test
    void malformedUnicodeEscapeFallsBackToDefaults(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("superchunk.properties");
        Files.writeString(cfgFile, "gpu.deviceFilter=\\u12\n");
        SuperChunkConfig cfg = SuperChunkConfig.loadOrCreate(cfgFile);
        assertEquals(SuperChunkConfig.defaults().prefetchRadius(), cfg.prefetchRadius());
    }
}
