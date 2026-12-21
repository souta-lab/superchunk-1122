package dev.superchunk.config;

import dev.superchunk.gpu.FpMode;
import dev.superchunk.gpu.GpuConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
        boolean existingRegionLookup,
        boolean directChunkEncode,
        boolean prefetchEnabled,
        int prefetchRadius,
        boolean lithiumBlockStateFlags,
        boolean lithiumAiPathing,
        boolean lithiumShapes,
        GpuConfig gpuConfig,
        DistConfig distConfig,
        // dist.* distribution cluster (FullSpeedLoading / PlayerLatencyMetrics /
        // ClientLink, transcribed from upstream 1.21.1 player.*). The config-package
        // classes (FullSpeedLoading, PlayerLatency, ClientLinkConfig) are the runtime
        // view used by hook sites; these record fields are the parsed/file view and
        // the default-file contents, kept in lockstep by fromProperties/writeDefaultFile.
        boolean distFullSpeedLoading,
        int distFullSpeedChunksPerTick,
        int distFullSpeedMaxUnackedBatches,
        boolean distLatencyMetrics,
        boolean distClientLink,
        int distClientLinkMaxChunksPerTick,
        int distClientLinkMaxInFlightChunks,
        int distClientLinkMaxInFlightMillis,
        boolean distClientLinkCameraOrder,
        double distClientLinkTickBudgetMillis,
        // q-superchunk-port-0247: No-Tick View Distance transcription toggles
        // (upstream notickvd Config keys, unified into superchunk.properties).
        // Appended at the end for the integrate/full-port-1213 union merge.
        boolean noTickVdEnabled,
        int noTickVdMaxConcurrentChunkLoads,
        boolean noTickVdCompatibilityMode,
        boolean noTickVdEnableExtRenderDistanceProtocol,
        boolean noTickVdEnsureChunkCorrectness,
        int clientMaxRenderDistance,
        // q-superchunk-port-0243: parallel populate toggles (appended at the
        // end for the integrate/full-port-1213 union merge).
        boolean populateParallel,
        int populateThreads,
        // q-superchunk-port-0272 re-review (2026-12-13): Lithium block.fluid.flow
        // adapted to BlockDynamicLiquid (BFS + diamond state cache).
        boolean lithiumFluidFlow,
        // C2ME chunk system (2026-12-13): status-scheduled chunk pipeline
        // (worldgen.chunkSystem). Appended at the end like the bundles above.
        boolean chunkSystemEnabled,
        // §2-26 (partial-prod lane, 2026-12-13): generator randoms are
        // FastRandom (bit-identical 48-bit LCG). Appended at the end.
        boolean fastRandom,
        // q-superchunk-port-0280 (2026-12-13): Lithium sectioned entity
        // movement tracking adapted to Chunk entity lists (hopper fast
        // paths). Appended at the end like the bundles above.
        boolean lithiumEntityTracking,
        // q-superchunk-port-0393 (census301 Phase 1A unit B): strict form of
        // the populated save guard for bit-exact measurement. When true, a
        // chunk that is still unpopulated when the save-wave budget runs out
        // is NOT saved as-is; its save is skipped and it stays dirty for the
        // next save wave. Default false keeps the bounded normal-operation
        // form (budget spent -> save proceeds as-is). Appended at the end
        // like the bundles above.
        boolean saveGuardStrict,
        // q-superchunk-port-0396 (census301 Phase 1A unit F): phase-trace
        // instrument. When true, every save attempt records the chunk's
        // sections hash and its cascade sources' populate-completion
        // times vs the save time (dev.superchunk.chunkio.PhaseTrace).
        // Measurement only; default false.
        boolean phaseTrace,
        // q-superchunk-port-0405 (Phase 1A PREREG-0404 §3-1B): unit E
        // (deterministic structure start pre-registration) on/off switch.
        // q-superchunk-port-0406: unit E rejected by the PREREG-0404 leg;
        // default is now false (E off). true re-enables E explicitly.
        boolean preregisterStructures,
        // q-superchunk-port-0473: EntityTracker race structural fix
        // (worldgen.deferEntitySpawns). When true, off-server-thread
        // WorldServer.spawnEntity calls are queued and drained on the
        // server thread (EntitySpawnDeferMixin + PendingEntitySpawns).
        // Default true; false restores the pre-fix behaviour exactly
        // (A/B leg switch).
        boolean deferEntitySpawns
) {
    /**
     * Distribution (delivery) features ported from upstream SuperChunk:
     * predictive generation ahead of fast-moving players (upstream
     * {@code player.predictiveGen}) and player-move ordering. Keys are
     * {@code dist.*} in this tree (upstream {@code player.predictiveGen.*}).
     */
    public record DistConfig(
            boolean predictiveGenEnabled,
            double lookaheadSeconds,
            int maxPredictedChunks,
            double minSpeedBps,
            int maxConcurrentPredictedLoads,
            int corridorWidthChunks,
            int recomputeIntervalTicks,
            double hitWindowSeconds,
            boolean logMetrics,
            boolean playerMoveOrderingEnabled,
            // q-superchunk-port-0242: VMP area player index (dist.playerIndex).
            boolean playerIndexEnabled
    ) {
        public static DistConfig defaults() {
            return new DistConfig(true, 4.0, 64, 8.0, 8, 5, 10, 10.0, false, true, true);
        }
    }

    // q-0243: pre-q-0243 positional signature kept as a delegating constructor
    // (populate off, dynamic default thread count; every later bundle at its
    // default) so existing callers/tests that build a config positionally keep
    // compiling unchanged.
    public SuperChunkConfig(boolean loggingVerbose, int worldgenThreads, boolean fastChunkBuilder,
                            boolean fastNoise, boolean threadLocalIntCache, boolean asyncChunkIo,
                            boolean prefetchEnabled, int prefetchRadius,
                            boolean lithiumBlockStateFlags, boolean lithiumAiPathing,
                            GpuConfig gpuConfig) {
        this(loggingVerbose, worldgenThreads, fastChunkBuilder, fastNoise, threadLocalIntCache,
                asyncChunkIo, true, true, prefetchEnabled, prefetchRadius, lithiumBlockStateFlags,
                lithiumAiPathing, true, gpuConfig, DistConfig.defaults(),
                false, 64, 10,
                false,
                true, 256, 1024, 250, true, 8.0,
                defaultNoTickVdEnabled(),
                defaultNoTickVdMaxConcurrentChunkLoads(),
                defaultNoTickVdCompatibilityMode(),
                defaultNoTickVdEnableExtRenderDistanceProtocol(),
                defaultNoTickVdEnsureChunkCorrectness(),
                defaultClientMaxRenderDistance(),
                false, defaultWorkerCount(), true, true, true, true, false, false, true,
                // q-superchunk-port-0473 (fix in q-0480): deferEntitySpawns
                // default on, matching defaults().
                true);
    }
    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Config");

    /**
     * Config file format/migration version written as {@code config.version}.
     * Version 1 (q-superchunk-port-0106) marks files that have been through the
     * one-time prefetchRadius old-default migration: pre-version files were
     * generated with every key written explicitly, so a written
     * {@code worldgen.prefetchRadius=1} (the pre-q-0104 default) cannot be told
     * apart from an explicit user choice. On first load such a file is migrated
     * 1 -&gt; 2 exactly once and stamped; afterwards an explicit 1 is respected.
     * Version 2 (q-superchunk-port-0107) adds the same one-time step for
     * {@code gpu.coalesceDwellMs}: files generated between q-0074 (key added,
     * default 250) and q-0077 (default flipped to 1200) carry an explicit 250
     * that is indistinguishable from a user choice, including files already
     * stamped version 1 with the 250 kept. Version &lt; 2 files with an
     * effective dwell of exactly 250 are migrated to 1200 once; the radius
     * step still applies only to version &lt; 1 files. Afterwards explicit
     * radius=1 / dwell=250 are respected.
     * Version 3 (q-superchunk-port-0108) covers {@code worldgen.threads},
     * whose default is dynamic ({@link #defaultWorkerCount()}). Generated
     * files used to write that value out as a plain number, freezing the
     * generating machine's CPU count into the file. Generated files now
     * write {@code worldgen.threads=auto}, resolved against the current
     * machine on every load. For version &lt; 3 files, a written number equal
     * to the current dynamic default is rewritten to {@code auto} once: that
     * is effect-preserving today and unfreezes the common same-machine case,
     * while any other number (an explicit pin, or a value frozen on a
     * different machine, which cannot be told apart from a pin) is left
     * alone. Afterwards an explicit number equal to the default is respected
     * as a pin.
     * Future default flips bump this version and add their own migration step.
     */
    static final int CURRENT_CONFIG_VERSION = 3;

    // One logical line decoded the way Properties decodes it: the key with
    // escapes resolved (config\.version, \\u0063onfig.version and friends
    // all name config.version, q-superchunk-port-0124), plus the span of the
    // first value token so a rewrite can swap just that token and keep the
    // original key spelling, separator and any trailing rest byte-for-byte.
    // hasSeparator is false only for a bare key with no separator at all.
    // Comment and blank lines parse to null.
    private record KeyLine(String key, boolean hasSeparator, int valueStart, int valueEnd) {
    }

    private static KeyLine parseKeyLine(String line) {
        int i = 0;
        while (i < line.length() && " \t\f".indexOf(line.charAt(i)) >= 0) {
            i++;
        }
        if (i >= line.length() || line.charAt(i) == '#' || line.charAt(i) == '!') {
            return null;
        }
        StringBuilder key = new StringBuilder();
        while (i < line.length()) {
            char c = line.charAt(i);
            if (c == '\\') {
                i = appendEscape(line, i, key);
            } else if (c == '=' || c == ':' || c == ' ' || c == '\t' || c == '\f') {
                break;
            } else {
                key.append(c);
                i++;
            }
        }
        int j = i;
        while (j < line.length() && " \t\f".indexOf(line.charAt(j)) >= 0) {
            j++;
        }
        boolean hasSeparator = j > i;
        if (j < line.length() && (line.charAt(j) == '=' || line.charAt(j) == ':')) {
            hasSeparator = true;
            j++;
            while (j < line.length() && " \t\f".indexOf(line.charAt(j)) >= 0) {
                j++;
            }
        }
        int valueEnd = j;
        while (valueEnd < line.length() && " \t\f".indexOf(line.charAt(valueEnd)) < 0) {
            // Escape-aware (q-superchunk-port-0125): an escaped blank is
            // part of the value (radius=\ 1 decodes to " 1", which trims
            // to the old default), so the token must span the escape and
            // what follows it instead of stopping at the blank and
            // leaving a " 1" residue behind the replacement.
            valueEnd += line.charAt(valueEnd) == '\\' && valueEnd + 1 < line.length() ? 2 : 1;
        }
        return new KeyLine(key.toString(), hasSeparator, j, valueEnd);
    }

    // Decode one Properties escape at line[i] == '\', append the decoded
    // char and return the index just past the escape. \\uXXXX is exactly
    // four hex digits; a malformed one cannot reach here because
    // Properties.load has already rejected the whole file, so it just
    // decodes to a char matching no target key. \t \n \r \f are the
    // control chars; any other escaped char stands for itself (\. \= \:
    // \<space> \\ ...), which is also why an escaped separator stays part
    // of the key. A trailing backslash at end of line decodes to nothing,
    // matching Properties at EOF.
    private static int appendEscape(String line, int i, StringBuilder out) {
        if (i + 1 >= line.length()) {
            return line.length();
        }
        char c = line.charAt(i + 1);
        switch (c) {
            case 't' -> out.append('\t');
            case 'n' -> out.append('\n');
            case 'r' -> out.append('\r');
            case 'f' -> out.append('\f');
            case 'u' -> {
                // Tolerate extra u's: runtimes that reject them never reach
                // here (load already failed), runtimes that accept them get
                // the same decoding Properties applied.
                int j = i + 1;
                while (j < line.length() && line.charAt(j) == 'u') {
                    j++;
                }
                if (j + 4 <= line.length()) {
                    try {
                        out.append((char) Integer.parseInt(line.substring(j, j + 4), 16));
                        return j + 4;
                    } catch (NumberFormatException ignored) {
                        // Unreachable, see above.
                    }
                }
                out.append('u');
            }
            default -> out.append(c);
        }
        return i + 2;
    }

    public static SuperChunkConfig defaults() {
        return new SuperChunkConfig(
                false,
                defaultWorkerCount(),
                true,
                true,
                true,
                true,
                true, // chunkio.existingRegionLookup (q-superchunk-port-0240)
                true, // chunkio.directEncode (q-superchunk-port-0250)
                true,
                // q-superchunk-port-0104: radius 1 -> 2 flip. q-0102 pair (ring-scan
                // memo in): urgent+undiscovered 35 -> 21, GEN unchanged, ring total
                // 356,800; cost resident 127 -> 254, wasteEvict 0 -> 18.
                2,
                // q-superchunk-port-0218: Lithium-original feature toggles.
                true,
                true,
                // q-superchunk-port-0241: Lithium shapes (collision box cache).
                true,
                GpuConfig.defaults(),
                DistConfig.defaults(),
                // dist.* defaults == upstream defaults (FullSpeedLoading/PlayerLatency/
                // ClientLinkConfig).
                false, 64, 10,
                false,
                true, 256, 1024, 250, true, 8.0,
                // q-superchunk-port-0247: No-Tick VD defaults (upstream values).
                defaultNoTickVdEnabled(),
                defaultNoTickVdMaxConcurrentChunkLoads(),
                defaultNoTickVdCompatibilityMode(),
                defaultNoTickVdEnableExtRenderDistanceProtocol(),
                defaultNoTickVdEnsureChunkCorrectness(),
                defaultClientMaxRenderDistance(),
                // q-superchunk-port-0243: populate defaults (dynamic count).
                // Default OFF (q-superchunk-port-0300, 2026-12-14): the
                // strict bit-exact gate (compare_mca.py, raw NBT payload)
                // returned NOT-EXACT in both arms of the sc-gate295-1214
                // gate (Phase 2 census267 and Phase 3 populateParallel),
                // with the divergence seated in LastUpdate tick drift of
                // the run harness. Until a 0-tick / tick-frozen harness
                // proves bit-exact, the strict bar keeps this opt-in;
                // the earlier default-ON rationale (submitHeld dedup)
                // does not by itself establish bit-exactness.
                false,
                defaultWorkerCount(),
                // q-superchunk-port-0272 re-review: lithium.fluidFlow default on.
                true,
                // C2ME chunk system default: on (eligible providers only;
                // worldgen.chunkSystem=false is the kill switch).
                true,
                // worldgen.fastRandom default: on (bit-identical series).
                true,
                // q-superchunk-port-0280: lithium.entityTracking default on.
                true,
                // q-superchunk-port-0393: chunkio.saveGuardStrict default off
                // (measurement-only strict form; normal operation keeps the
                // bounded save-as-is fallback).
                false,
                // q-superchunk-port-0396: chunkio.phaseTrace default off.
                false,
                // q-superchunk-port-0406: worldgen.preregisterStructures default OFF.
                // Unit E was rejected by the PREREG-0404 C/T leg (q-0405):
                // inner single-type T=102 vs C=132 (77.3%), target resolution
                // 19.2%, all criteria 1-5 unmet. The switch stays so the code
                // path can be re-enabled explicitly for a future re-test, but
                // rejected behaviour must not be the default.
                false,
                // q-superchunk-port-0473: worldgen.deferEntitySpawns default on.
                true
        );
    }

    public static boolean defaultNoTickVdEnabled() {
        return true;
    }

    public static int defaultNoTickVdMaxConcurrentChunkLoads() {
        return defaultWorkerCount() + 1;
    }

    public static boolean defaultNoTickVdCompatibilityMode() {
        return true;
    }

    public static boolean defaultNoTickVdEnableExtRenderDistanceProtocol() {
        return true;
    }

    public static boolean defaultNoTickVdEnsureChunkCorrectness() {
        return false;
    }

    public static int defaultClientMaxRenderDistance() {
        return 32;
    }

    public static int defaultWorkerCount() {
        int cpus = Runtime.getRuntime().availableProcessors();
        return Math.max(1, Math.min(8, cpus - 1));
    }

    public static SuperChunkConfig loadOrCreate(Path path) {
        if (Files.exists(path)) {
            byte[] raw;
            Properties props = new Properties();
            try {
                raw = stripUtf8Bom(Files.readAllBytes(path));
                // Properties.load(InputStream) decodes ISO-8859-1 and throws
                // IllegalArgumentException (not IOException) on malformed
                // unicode escapes; both mean "unreadable, use defaults".
                props.load(new ByteArrayInputStream(raw));
            } catch (IOException | IllegalArgumentException e) {
                LOGGER.warn("Failed to read {}; using defaults: {}", path, e.getMessage());
                return defaults();
            }
            int version = parseConfigVersion(props);
            if (version > CURRENT_CONFIG_VERSION) {
                LOGGER.warn("Config {} has config.version={} newer than supported {}; loading as-is",
                        path, version, CURRENT_CONFIG_VERSION);
                return fromProperties(props);
            }
            if (version == CURRENT_CONFIG_VERSION) {
                return fromProperties(props);
            }
            return migrateLegacyConfig(path, raw, props, version);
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

    /**
     * Drop a leading UTF-8 BOM (q-superchunk-port-0125). Properties.load
     * (ISO-8859-1) does not strip it, so an editor-saved BOM turned the
     * first key into a different key: a stamped version-3 file read as
     * version 0 and its explicit old-default values were migrated away.
     * Stripping before the parse (and before migration, which rewrites
     * from the same bytes) makes the first line count as written; a
     * current-version file is left on disk untouched, BOM included.
     */
    private static byte[] stripUtf8Bom(byte[] raw) {
        if (raw.length >= 3
                && raw[0] == (byte) 0xEF && raw[1] == (byte) 0xBB && raw[2] == (byte) 0xBF) {
            byte[] stripped = new byte[raw.length - 3];
            System.arraycopy(raw, 3, stripped, 0, stripped.length);
            return stripped;
        }
        return raw;
    }

    /** Missing or unparsable {@code config.version} counts as version 0 (legacy). */
    private static int parseConfigVersion(Properties props) {
        String raw = props.getProperty("config.version");
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * One-time migration of a pre-current-version config file
     * (q-superchunk-port-0106/0107/0108). For version &lt; 1 files, an effective
     * {@code worldgen.prefetchRadius} of exactly the old default 1 is
     * rewritten to the current default 2. For version &lt; 2 files, an
     * effective {@code gpu.coalesceDwellMs} of exactly the old default 250 is
     * rewritten to the current default 1200. For version &lt; 3 files, an
     * effective {@code worldgen.threads} equal to the current dynamic
     * default is rewritten to {@code auto}. Any other value (missing,
     * unparsable, out of range, or simply not the old default) is left alone.
     * Either way the file is stamped with the current version so this never
     * runs again and later explicit old-default values stick. Editing is
     * logical-line-based (continuation-aware, q-superchunk-port-0123; keys
     * compared after Properties escape decoding, q-superchunk-port-0124)
     * over the ISO-8859-1
     * decoding {@link Properties#load} uses (byte-preserving), so comments,
     * unknown keys, line endings and non-ASCII bytes survive untouched. The
     * rewrite is a single temp-file-plus-move; on failure the file is left
     * unstamped (migration retries next launch) and the unmigrated values are
     * returned so runtime state never disagrees with the file on disk.
     */
    private static SuperChunkConfig migrateLegacyConfig(Path path, byte[] raw, Properties props, int version) {
        boolean migrateRadius = version < 1
                && Integer.valueOf(1).equals(parseRawInt(props, "worldgen.prefetchRadius"));
        boolean migrateDwell = version < 2
                && Integer.valueOf(250).equals(parseRawInt(props, "gpu.coalesceDwellMs"));
        boolean migrateThreads = Integer.valueOf(defaultWorkerCount())
                .equals(parseRawInt(props, "worldgen.threads"));
        String content = new String(raw, StandardCharsets.ISO_8859_1);
        String migrated = stampConfigVersion(content, migrateRadius, migrateDwell, migrateThreads);
        try {
            writeAtomically(path, migrated.getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            LOGGER.warn("Failed to migrate legacy config {}; will retry next launch: {}",
                    path, e.getMessage());
            return fromProperties(props);
        }
        LOGGER.info("Migrated legacy config {} to config.version={}{}{}{}", path, CURRENT_CONFIG_VERSION,
                migrateRadius ? " (worldgen.prefetchRadius 1 -> 2, old default)" : "",
                migrateDwell ? " (gpu.coalesceDwellMs 250 -> 1200, old default)" : "",
                migrateThreads ? " (worldgen.threads " + defaultWorkerCount() + " -> auto, dynamic default)" : "");
        Properties migratedProps = new Properties();
        try {
            migratedProps.load(new ByteArrayInputStream(migrated.getBytes(StandardCharsets.ISO_8859_1)));
        } catch (IOException | IllegalArgumentException e) {
            // Cannot happen: the original parsed and only value tokens changed.
            return fromProperties(props);
        }
        return fromProperties(migratedProps);
    }

    private static String stampConfigVersion(String content, boolean migrateRadius, boolean migrateDwell,
                                             boolean migrateThreads) {
        StringBuilder out = new StringBuilder(content.length() + 32);
        boolean sawVersion = false;
        // Edit logical lines, not physical ones (q-superchunk-port-0123):
        // Properties joins a line ending in an odd number of backslashes
        // with the next (leading blanks stripped; comment lines never
        // continue). Matching physical lines alone let a continuation
        // swallow the version stamp (re-migrating forever), left orphan
        // fragments of split values, and missed keys split across lines.
        // Non-target logical lines are emitted byte-for-byte; a rewritten
        // one collapses to a single line with the group's last terminator.
        int start = 0;
        while (start < content.length()) {
            java.util.List<String[]> group = new java.util.ArrayList<>();
            boolean continues;
            do {
                int end = start;
                while (end < content.length() && content.charAt(end) != '\n' && content.charAt(end) != '\r') {
                    end++;
                }
                String line = content.substring(start, end);
                String terminator;
                if (end < content.length() && content.charAt(end) == '\r'
                        && end + 1 < content.length() && content.charAt(end + 1) == '\n') {
                    terminator = "\r\n";
                    start = end + 2;
                } else if (end < content.length()) {
                    terminator = content.substring(end, end + 1);
                    start = end + 1;
                } else {
                    terminator = "";
                    start = end;
                }
                group.add(new String[]{line, terminator});
                continues = !terminator.isEmpty() && start < content.length()
                        && endsWithOddBackslashes(line)
                        && !(group.size() == 1 && isCommentLine(line));
            } while (continues);
            StringBuilder logical = new StringBuilder();
            for (int i = 0; i < group.size(); i++) {
                String segment = group.get(i)[0];
                if (i > 0) {
                    int first = 0;
                    while (first < segment.length() && " \t\f".indexOf(segment.charAt(first)) >= 0) {
                        first++;
                    }
                    segment = segment.substring(first);
                }
                if (i < group.size() - 1) {
                    segment = segment.substring(0, segment.length() - 1);
                }
                logical.append(segment);
            }
            String line = logical.toString();
            KeyLine keyLine = parseKeyLine(line);
            String rewritten = null;
            if (keyLine != null && keyLine.key().equals("config.version")) {
                // Every occurrence, bare ones included: Properties gives a
                // bare key an empty value and last-wins would override a
                // prepended stamp, so rewrite it too. Canonical rewrite:
                // Properties has no inline comments, so any trailing junk
                // would keep the stamp unparsable forever.
                sawVersion = true;
                rewritten = "config.version=" + CURRENT_CONFIG_VERSION;
            } else if (keyLine != null && keyLine.hasSeparator() && migrateRadius
                    && keyLine.key().equals("worldgen.prefetchRadius")) {
                // All occurrences: Properties is last-wins, and rewriting every
                // 1 keeps the effective value 2 regardless of duplicate order.
                rewritten = replaceValueToken(line, keyLine, "2");
            } else if (keyLine != null && keyLine.hasSeparator() && migrateDwell
                    && keyLine.key().equals("gpu.coalesceDwellMs")) {
                rewritten = replaceValueToken(line, keyLine, "1200");
            } else if (keyLine != null && keyLine.hasSeparator() && migrateThreads
                    && keyLine.key().equals("worldgen.threads")) {
                rewritten = replaceValueToken(line, keyLine, "auto");
            }
            if (rewritten != null) {
                out.append(rewritten).append(group.get(group.size() - 1)[1]);
            } else {
                for (String[] segment : group) {
                    out.append(segment[0]).append(segment[1]);
                }
            }
        }
        if (!sawVersion) {
            // Prepend rather than append: a trailing continuation backslash on
            // the last line would swallow an appended line into its value.
            // Match the file's first line terminator so a CRLF (or CR-only)
            // file does not gain a lone LF stamp line (q-superchunk-port-0122/0128).
            int firstLf = content.indexOf('\n');
            int firstCr = content.indexOf('\r');
            String terminator = firstCr >= 0 && (firstLf < 0 || firstCr < firstLf)
                    ? (firstCr + 1 < content.length() && content.charAt(firstCr + 1) == '\n' ? "\r\n" : "\r")
                    : "\n";
            out.insert(0, "config.version=" + CURRENT_CONFIG_VERSION + terminator);
        }
        return out.toString();
    }

    private static boolean endsWithOddBackslashes(String line) {
        int count = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            count++;
        }
        return count % 2 == 1;
    }

    private static boolean isCommentLine(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '#' || c == '!') {
                return true;
            }
            if (c != ' ' && c != '\t' && c != '\f') {
                return false;
            }
        }
        return false;
    }

    private static String replaceValueToken(String line, KeyLine keyLine, String newValue) {
        return line.substring(0, keyLine.valueStart()) + newValue + line.substring(keyLine.valueEnd());
    }

    private static void writeAtomically(Path path, byte[] bytes) throws IOException {
        Path dir = path.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(dir, "superchunk", ".properties.tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** Exact written integer value, or null if missing/unparsable (no clamping). */
    private static Integer parseRawInt(Properties props, String key) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Pure parse with no migration: legacy {@code prefetchRadius=1} /
     * {@code coalesceDwellMs=250} stay as written here. Migration happens only
     * on the file path in {@link #loadOrCreate}. {@code worldgen.threads=auto}
     * (q-superchunk-port-0108) resolves to the dynamic default; a plain
     * number is an explicit pin.
     */
    /**
     * Properties snapshot for the config-package runtime views (upstream:
     * {@code SuperChunkConfig.get()}). Set by {@link #loadOrCreate} / {@link #fromProperties};
     * lazily loaded from {@code superchunk.properties} in the Forge config dir when a hook
     * class is first touched before preInit (mixin plugin apply time), so the dist.*
     * static-final views see the real file. Never throws.
     */
    private static volatile Properties snapshot;

    public static Properties getSnapshot() {
        Properties s = snapshot;
        if (s != null) {
            return s;
        }
        synchronized (SuperChunkConfig.class) {
            if (snapshot != null) {
                return snapshot;
            }
            Properties loaded = new Properties();
            try {
                java.io.File dir = net.minecraftforge.fml.common.Loader.instance().getConfigDir();
                java.nio.file.Path path = dir.toPath().resolve("superchunk.properties");
                if (Files.exists(path)) {
                    try (java.io.InputStream in = Files.newInputStream(path)) {
                        loaded.load(in);
                    }
                }
            } catch (Throwable ignored) {
                // Loader not ready yet: empty snapshot == all defaults.
            }
            snapshot = loaded;
            return loaded;
        }
    }

    public static SuperChunkConfig fromProperties(Properties props) {
        if (props != null) {
            snapshot = props;
        }
        SuperChunkConfig def = defaults();
        boolean verbose = parseBool(props, "logging.verbose", def.loggingVerbose());
        int threads = parseThreads(props, def.worldgenThreads());
        boolean fastChunkBuilder = parseBool(props, "worldgen.fastChunkBuilder", def.fastChunkBuilder());
        boolean fastNoise = parseBool(props, "worldgen.fastNoise", def.fastNoise());
        boolean tlIntCache = parseBool(props, "worldgen.threadLocalIntCache", def.threadLocalIntCache());
        boolean asyncChunkIo = parseBool(props, "chunkio.async", def.asyncChunkIo());
        boolean existingRegionLookup = parseBool(props, "chunkio.existingRegionLookup", def.existingRegionLookup());
        boolean directChunkEncode = parseBool(props, "chunkio.directEncode", def.directChunkEncode());
        boolean prefetchEnabled = parseBool(props, "worldgen.prefetch", def.prefetchEnabled());
        int prefetchRadius = parseInt(props, "worldgen.prefetchRadius", def.prefetchRadius(), 0, 3);
        boolean lithiumBlockStateFlags = parseBool(props, "lithium.blockStateFlags", def.lithiumBlockStateFlags());
        boolean lithiumAiPathing = parseBool(props, "lithium.aiPathing", def.lithiumAiPathing());
        boolean lithiumShapes = parseBool(props, "lithium.shapes", def.lithiumShapes());
        boolean populateParallel = parseBool(props, "worldgen.populateParallel", def.populateParallel());
        int populateThreads = parseAutoInt(props, "worldgen.populateThreads", def.populateThreads(), 1, 64);
        boolean lithiumFluidFlow = parseBool(props, "lithium.fluidFlow", def.lithiumFluidFlow());
        boolean chunkSystemEnabled = parseBool(props, "worldgen.chunkSystem", def.chunkSystemEnabled());
        boolean fastRandom = parseBool(props, "worldgen.fastRandom", def.fastRandom());
        boolean lithiumEntityTracking = parseBool(props, "lithium.entityTracking", def.lithiumEntityTracking());
        boolean saveGuardStrict = parseBool(props, "chunkio.saveGuardStrict", def.saveGuardStrict());
        boolean phaseTrace = parseBool(props, "chunkio.phaseTrace", def.phaseTrace());
        boolean preregisterStructures = parseBool(props, "worldgen.preregisterStructures", def.preregisterStructures());
        boolean deferEntitySpawns = parseBool(props, "worldgen.deferEntitySpawns", def.deferEntitySpawns());

        boolean gpuEnabled = parseBool(props, "gpu.enabled", def.gpuConfig().enabled());
        FpMode desiredFp = FpMode.parse(props.getProperty("gpu.desiredFp"), def.gpuConfig().desiredFp());
        String deviceFilter = props.getProperty("gpu.deviceFilter", def.gpuConfig().deviceFilter()).trim();
        int batchLimit = parseInt(props, "gpu.batchLimit", def.gpuConfig().batchLimit(), 1, 128);
        int batchWindowMicros = parseInt(props, "gpu.batchWindowMicros", def.gpuConfig().batchWindowMicros(), 0, 50_000);
        int coalesceThreshold = parseInt(props, "gpu.coalesceThreshold", def.gpuConfig().coalesceThreshold(), 0, 128);
        int coalesceDwellMs = parseInt(props, "gpu.coalesceDwellMs", def.gpuConfig().coalesceDwellMs(), 0, 10_000);
        int coalesceCap = parseInt(props, "gpu.coalesceCap", def.gpuConfig().coalesceCap(), 1, 1024);
        int batchPipelineDepth = parseInt(props, "gpu.batchPipelineDepth", def.gpuConfig().batchPipelineDepth(), 1, 8);
        boolean asyncReadback = parseBool(props, "gpu.asyncReadback", def.gpuConfig().asyncReadback());

        GpuConfig gpu = new GpuConfig(gpuEnabled, desiredFp, deviceFilter, batchLimit, batchWindowMicros,
                coalesceThreshold, coalesceDwellMs, coalesceCap, batchPipelineDepth, asyncReadback);

        // dist.* (distribution): predictive generation, upstream player.predictiveGen.*
        boolean distPredicted = parseBool(props, "dist.predictiveGen", def.distConfig().predictiveGenEnabled());
        double distLookahead = parseDouble(props, "dist.predictiveGen.lookaheadSeconds", def.distConfig().lookaheadSeconds(), 0.5, 30.0);
        int distMaxPredicted = parseInt(props, "dist.predictiveGen.maxPredictedChunks", def.distConfig().maxPredictedChunks(), 1, 1024);
        double distMinSpeed = parseDouble(props, "dist.predictiveGen.minSpeedBps", def.distConfig().minSpeedBps(), 0.5, 500.0);
        int distMaxConcurrent = parseInt(props, "dist.predictiveGen.maxConcurrentPredictedLoads", def.distConfig().maxConcurrentPredictedLoads(), 1, 256);
        int distCorridorWidth = parseInt(props, "dist.predictiveGen.corridorWidthChunks", def.distConfig().corridorWidthChunks(), 1, 15);
        int distRecompute = parseInt(props, "dist.predictiveGen.recomputeIntervalTicks", def.distConfig().recomputeIntervalTicks(), 1, 100);
        double distHitWindow = parseDouble(props, "dist.predictiveGen.hitWindowSeconds", def.distConfig().hitWindowSeconds(), 1.0, 120.0);
        boolean distLogMetrics = parseBool(props, "dist.predictiveGen.logMetrics", def.distConfig().logMetrics());
        boolean distPlayerMove = parseBool(props, "dist.playerMoveOrdering", def.distConfig().playerMoveOrderingEnabled());
        boolean distPlayerIndex = parseBool(props, "dist.playerIndex", def.distConfig().playerIndexEnabled());
        DistConfig dist = new DistConfig(distPredicted, distLookahead, distMaxPredicted, distMinSpeed,
                distMaxConcurrent, distCorridorWidth, distRecompute, distHitWindow, distLogMetrics, distPlayerMove,
                distPlayerIndex);
        boolean distFullSpeed = parseBool(props, "dist.fullSpeedLoading", def.distFullSpeedLoading());
        int distFullSpeedChunks = parseInt(props, "dist.fullSpeedLoading.chunksPerTick", def.distFullSpeedChunksPerTick(), 1, 512);
        int distFullSpeedUnacked = parseInt(props, "dist.fullSpeedLoading.maxUnackedBatches", def.distFullSpeedMaxUnackedBatches(), 1, 1000);
        boolean distLatency = parseBool(props, "dist.latencyMetrics", def.distLatencyMetrics());
        boolean distClientLink = parseBool(props, "dist.clientLink", def.distClientLink());
        int distClPerTick = parseInt(props, "dist.clientLink.maxChunksPerTick", def.distClientLinkMaxChunksPerTick(), 1, 2048);
        int distClInFlight = parseInt(props, "dist.clientLink.maxInFlightChunks", def.distClientLinkMaxInFlightChunks(), 64, 16384);
        int distClInFlightMs = parseInt(props, "dist.clientLink.maxInFlightMillis", def.distClientLinkMaxInFlightMillis(), 50, 30000);
        boolean distClCamera = parseBool(props, "dist.clientLink.cameraOrder", def.distClientLinkCameraOrder());
        double distClBudget = parseDouble(props, "dist.clientLink.tickBudgetMillis", def.distClientLinkTickBudgetMillis(), 0.0, 40.0);
        boolean noTickVdEnabled = parseBool(props, "notickvd.enabled", def.noTickVdEnabled());
        int noTickVdMaxConcurrentChunkLoads = parseInt(props, "notickvd.maxConcurrentChunkLoads",
                def.noTickVdMaxConcurrentChunkLoads(), 1, 1024);
        boolean noTickVdCompatibilityMode = parseBool(props, "notickvd.compatibilityMode",
                def.noTickVdCompatibilityMode());
        boolean noTickVdEnableExtRenderDistanceProtocol = parseBool(props,
                "notickvd.enableExtRenderDistanceProtocol", def.noTickVdEnableExtRenderDistanceProtocol());
        boolean noTickVdEnsureChunkCorrectness = parseBool(props, "notickvd.ensureChunkCorrectness",
                def.noTickVdEnsureChunkCorrectness());
        int clientMaxRenderDistance = parseInt(props, "client.maxRenderDistance",
                def.clientMaxRenderDistance(), 32, 512);
        return new SuperChunkConfig(verbose, threads, fastChunkBuilder, fastNoise, tlIntCache, asyncChunkIo, existingRegionLookup, directChunkEncode,
                prefetchEnabled, prefetchRadius,
                lithiumBlockStateFlags, lithiumAiPathing, lithiumShapes, gpu, dist,
                distFullSpeed, distFullSpeedChunks, distFullSpeedUnacked, distLatency,
                distClientLink, distClPerTick, distClInFlight, distClInFlightMs, distClCamera, distClBudget,
                noTickVdEnabled, noTickVdMaxConcurrentChunkLoads, noTickVdCompatibilityMode,
                noTickVdEnableExtRenderDistanceProtocol, noTickVdEnsureChunkCorrectness,
                clientMaxRenderDistance, populateParallel, populateThreads, lithiumFluidFlow, chunkSystemEnabled,
                fastRandom, lithiumEntityTracking, saveGuardStrict, phaseTrace, preregisterStructures,
                deferEntitySpawns);
    }

    private static int parseThreads(Properties props, int def) {
        return parseAutoInt(props, "worldgen.threads", def, 1, 64);
    }

    // "auto" resolves to the supplied dynamic default on every load (same
    // contract as worldgen.threads, q-superchunk-port-0108); a plain number
    // is an explicit pin clamped to [min, max].
    private static int parseAutoInt(Properties props, String key, int def, int min, int max) {
        String raw = props.getProperty(key);
        if (raw != null && raw.trim().equalsIgnoreCase("auto")) {
            return def;
        }
        return parseInt(props, key, def, min, max);
    }

    public static void writeDefaultFile(Path path, SuperChunkConfig cfg) throws IOException {
        // q-superchunk-port-0108: a cfg carrying the dynamic default is
        // written as "auto" so the value tracks the machine instead of
        // freezing; a non-default cfg keeps its explicit pin.
        String threadsToken = cfg.worldgenThreads() == defaultWorkerCount()
                ? "auto" : Integer.toString(cfg.worldgenThreads());
        String populateThreadsToken = cfg.populateThreads() == defaultWorkerCount()
                ? "auto" : Integer.toString(cfg.populateThreads());
        String content = """
                # SuperChunk 1.12.2 (Cleanroom) configuration
                # Delete this file to regenerate defaults.
                # config.version marks applied default migrations; do not remove it.
                config.version=%d

                # Logging
                logging.verbose=%s

                # CPU worldgen & async IO
                # Worker threads: "auto" = max(1, min(8, cpus-1)), resolved on
                # every launch (q-superchunk-port-0108); a plain number pins
                # it (clamped to 1-64). "auto" matching ignores case/space.
                worldgen.threads=%s
                worldgen.fastChunkBuilder=%s
                worldgen.fastNoise=%s
                worldgen.threadLocalIntCache=%s
                chunkio.async=%s
                chunkio.existingRegionLookup=%s
                chunkio.directEncode=%s
                # Populated save guard strict form (q-superchunk-port-0393,
                # default off): for bit-exact measurement only. When true, a
                # chunk still unpopulated when the save-wave budget runs out
                # is not saved as-is; the save is skipped and the chunk stays
                # dirty for the next save wave. Normal operation leaves this
                # off (bounded budget, then save proceeds as-is).
                chunkio.saveGuardStrict=%s
                # Phase-trace instrument (q-superchunk-port-0396, default off,
                # measurement only): see chunkio.saveGuardStrict above.
                chunkio.phaseTrace=%s
                # Unit E structure pre-registration (q-superchunk-port-0405,
                # default on): set false for the Phase 1A control arm.
                worldgen.preregisterStructures=%s
                worldgen.prefetch=%s
                # Prefetch ring radius (0-3). Default 2 since q-superchunk-port-0104.
                # Pre-version files with the old default 1 are migrated to 2 once
                # (q-superchunk-port-0106); once stamped, an explicit 1 is kept.
                worldgen.prefetchRadius=%d
                # Parallel populate (q-0243, opt-in, default off): run chunk
                # decoration (populate) on a worker pool instead of the server
                # thread, joined in provideChunk when the chunk is used.
                # Only affects the prefetch consumption path. Thread count:
                # "auto" = same dynamic default as worldgen.threads; a plain
                # number pins it (clamped to 1-64).
                worldgen.populateParallel=%s
                worldgen.populateThreads=%s
                # Entity spawn deferral (q-0473, default on): entity spawns
                # requested off the server thread (parallel populate workers)
                # are queued and executed on the server thread, keeping
                # EntityTracker server-thread-confined. Set to false to
                # restore the pre-fix behaviour exactly (A/B legs).
                worldgen.deferEntitySpawns=%s
                # C2ME chunk system (2026-12-13, default on): provideChunk is
                # served by the status-scheduled chunk pipeline (disk load /
                # generation ahead on workers, registration on the server
                # thread, decoration on workers once the 3x3 neighbourhood
                # is loaded) for the exact vanilla generators. Set to false
                # to fall back to the prefetch/populate wiring above.
                worldgen.chunkSystem=%s
                # Generator random simplification (default on): the world
                # generators' seeded Random is a bit-identical FastRandom
                # (same 48-bit LCG, allocation-light). World output is
                # unchanged; set to false for the vanilla Random class.
                worldgen.fastRandom=%s

                # Lighting: Pulsar is the base lighting engine and a
                # required dependency: SuperChunk does not load without
                # Pulsar installed, and ships no propagation engine of
                # its own (q-superchunk-port-0239). On top of that base,
                # SuperChunk stacks its own feed/query layers
                # (q-superchunk-port-0262): the primer-to-chunk builder
                # (worldgen.fastChunkBuilder) runs alongside Pulsar, and
                # lithium.blockStateFlags below serves the Forge light
                # hooks from a per-state cache. There are no lighting.*
                # keys; keys left over from older versions are ignored.

                # Lithium-original features (q-superchunk-port-0218). Each
                # feature is individually toggleable; features whose domain
                # LoliASM already covers are not implemented (see PLAN 4.1).
                lithium.blockStateFlags=%s
                lithium.aiPathing=%s
                lithium.shapes=%s
                # Fluid flow search (Lithium block.fluid.flow adapted to
                # BlockDynamicLiquid): BFS + cached block states instead of
                # the vanilla recursive slope search (q-0272 re-review).
                lithium.fluidFlow=%s
                # Sectioned entity movement tracking (Lithium entity
                # tracking adapted to 1.12.2 Chunk entity lists): hopper
                # entity scans are skipped while nothing moved in range
                # (q-superchunk-port-0280).
                lithium.entityTracking=%s

                # Vulkan GPU terrain offload (opt-in; falls back to CPU if unavailable)
                gpu.enabled=%s
                # fp64 / fp32 / auto (true=fp64, false=auto); unknown -> fp64.
                gpu.desiredFp=%s
                gpu.deviceFilter=%s
                # Ranges (out-of-range numbers are clamped): batchLimit 1-128,
                # batchWindowMicros 0-50000, coalesceThreshold 0-128
                # (below 2 disables coalescing), coalesceCap 1-1024.
                gpu.batchLimit=%d
                gpu.batchWindowMicros=%d
                gpu.coalesceThreshold=%d
                # Coalesce dwell (ms, 0-10000). Default 1200 since
                # q-superchunk-port-0077; pre-version-2 files with the old
                # default 250 are migrated once (q-superchunk-port-0107);
                # once stamped, an explicit 250 is kept.
                gpu.coalesceDwellMs=%d
                gpu.coalesceCap=%d
                # Multi-slot dispatch pipeline (q-superchunk-port-0281):
                # batchPipelineDepth 1-8 in-flight dispatch slots in the VK
                # backend (1 = the serialised shape every measurement on
                # record used); asyncReadback lets the Overworld collector
                # complete a submitted batch's readback at first use
                # instead of parking on the fence inside the dispatch.
                gpu.batchPipelineDepth=%d
                gpu.asyncReadback=%s

                # Distribution (delivery): predictive generation ahead of
                # fast-moving players (upstream player.predictiveGen.*).
                # Corridor chunks are loaded via ChunkProviderServer.provideChunk
                # (1.12.2 has no notickvd/FlowSched ticket pipeline).
                dist.predictiveGen=%s
                dist.predictiveGen.lookaheadSeconds=%s
                dist.predictiveGen.maxPredictedChunks=%d
                dist.predictiveGen.minSpeedBps=%s
                dist.predictiveGen.maxConcurrentPredictedLoads=%d
                dist.predictiveGen.corridorWidthChunks=%d
                dist.predictiveGen.recomputeIntervalTicks=%d
                dist.predictiveGen.hitWindowSeconds=%s
                dist.predictiveGen.logMetrics=%s
                # Player-move ordering hook (upstream player_move mixin).
                dist.playerMoveOrdering=%s
                # VMP area player index (upstream VMP player watching).
                dist.playerIndex=%s
                # Distribution cluster (dist.*): transcribed from upstream 1.21.1
                # player.fullSpeedLoading / player.latencyMetrics / player.clientLink.
                # Full-speed chunk sending: pins PlayerChunkMap.tick per-tick caps
                # (49 generate+send, 81 pending-send) instead of vanilla constants.
                dist.fullSpeedLoading=%s
                # Ranges clamped: chunksPerTick 1-512, maxUnackedBatches 1-1000.
                dist.fullSpeedLoading.chunksPerTick=%d
                dist.fullSpeedLoading.maxUnackedBatches=%d
                # dist.playerLatency.sendAtChunkSending / .priorityBias exist upstream
                # but have no 1.12.2 counterpart and are not written here (see
                # config/PlayerLatency.java PORT-NOTE).
                # Proof metrics: 1s [player-latency] log lines (log-only; needs
                # logging.verbose=true, as upstream's LogQuieter gate).
                dist.latencyMetrics=%s
                # ClientLink: faster delivery for clients running the SuperChunk
                # Client mod (in testing upstream). Clients that never hello are
                # sent to exactly as before.
                dist.clientLink=%s
                # Ranges clamped: maxChunksPerTick 1-2048, maxInFlightChunks
                # 64-16384, maxInFlightMillis 50-30000, tickBudgetMillis 0-40.
                dist.clientLink.maxChunksPerTick=%d
                dist.clientLink.maxInFlightChunks=%d
                dist.clientLink.maxInFlightMillis=%d
                dist.clientLink.cameraOrder=%s
                dist.clientLink.tickBudgetMillis=%s

                # No-Tick View Distance (q-superchunk-port-0247 transcription of
                # upstream C2ME notickvd; unified into superchunk.properties).
                # Loads/sends the view ring beyond simulation distance without
                # ticking those chunks. notickvd.enabled gates every notickvd
                # mixin at plugin time.
                notickvd.enabled=%s
                # Max concurrent no-tick chunk loads per world (1-1024).
                notickvd.maxConcurrentChunkLoads=%d
                # Compatibility chunk-sending mode (upstream semantics; see
                # notickvd MixinThreadedAnvilChunkStorage Note (1.12.2):).
                notickvd.compatibilityMode=%s
                # Extended render distance protocol (client.maxRenderDistance > 32).
                notickvd.enableExtRenderDistanceProtocol=%s
                # Send chunks twice (once no-tick, once vanilla) for correctness;
                # increases network load.
                notickvd.ensureChunkCorrectness=%s
                # Client-side slider cap for extended render distance (32-512).
                client.maxRenderDistance=%d
                """.formatted(
                CURRENT_CONFIG_VERSION,
                cfg.loggingVerbose(),
                threadsToken,
                cfg.fastChunkBuilder(),
                cfg.fastNoise(),
                cfg.threadLocalIntCache(),
                cfg.asyncChunkIo(),
                cfg.existingRegionLookup(),
                cfg.directChunkEncode(),
                cfg.saveGuardStrict(),
                cfg.phaseTrace(),
                cfg.preregisterStructures(),
                cfg.prefetchEnabled(),
                cfg.prefetchRadius(),
                cfg.populateParallel(),
                populateThreadsToken,
                cfg.deferEntitySpawns(),
                cfg.chunkSystemEnabled(),
                cfg.fastRandom(),
                cfg.lithiumBlockStateFlags(),
                cfg.lithiumAiPathing(),
                cfg.lithiumShapes(),
                cfg.lithiumFluidFlow(),
                cfg.lithiumEntityTracking(),
                cfg.gpuConfig().enabled(),
                cfg.gpuConfig().desiredFp().token(),
                cfg.gpuConfig().deviceFilter(),
                cfg.gpuConfig().batchLimit(),
                cfg.gpuConfig().batchWindowMicros(),
                cfg.gpuConfig().coalesceThreshold(),
                cfg.gpuConfig().coalesceDwellMs(),
                cfg.gpuConfig().coalesceCap(),
                cfg.gpuConfig().batchPipelineDepth(),
                cfg.gpuConfig().asyncReadback(),
                cfg.distConfig().predictiveGenEnabled(),
                cfg.distConfig().lookaheadSeconds(),
                cfg.distConfig().maxPredictedChunks(),
                cfg.distConfig().minSpeedBps(),
                cfg.distConfig().maxConcurrentPredictedLoads(),
                cfg.distConfig().corridorWidthChunks(),
                cfg.distConfig().recomputeIntervalTicks(),
                cfg.distConfig().hitWindowSeconds(),
                cfg.distConfig().logMetrics(),
                cfg.distConfig().playerMoveOrderingEnabled(),
                cfg.distConfig().playerIndexEnabled(),
                cfg.distFullSpeedLoading(),
                cfg.distFullSpeedChunksPerTick(),
                cfg.distFullSpeedMaxUnackedBatches(),
                cfg.distLatencyMetrics(),
                cfg.distClientLink(),
                cfg.distClientLinkMaxChunksPerTick(),
                cfg.distClientLinkMaxInFlightChunks(),
                cfg.distClientLinkMaxInFlightMillis(),
                cfg.distClientLinkCameraOrder(),
                Double.toString(cfg.distClientLinkTickBudgetMillis()),
                cfg.noTickVdEnabled(),
                cfg.noTickVdMaxConcurrentChunkLoads(),
                cfg.noTickVdCompatibilityMode(),
                cfg.noTickVdEnableExtRenderDistanceProtocol(),
                cfg.noTickVdEnsureChunkCorrectness(),
                cfg.clientMaxRenderDistance()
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

    private static double parseDouble(Properties props, String key, double def, double min, double max) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return def;
        }
        try {
            double parsed = Double.parseDouble(raw.trim());
            if (Double.isNaN(parsed)) {
                return def;
            }
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException ignored) {
            return def;
        }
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
