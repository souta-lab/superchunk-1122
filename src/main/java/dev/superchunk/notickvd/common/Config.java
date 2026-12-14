package dev.superchunk.notickvd.common;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.config.SuperChunkConfig;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.Config}.
 *
 * <p>Upstream values came from C2ME's ConfigSystem
 * ({@code noTickViewDistance.*}). The 1.12.2 counterparts live in the unified
 * {@code superchunk.properties} and are parsed by
 * {@link SuperChunkConfig} ({@code notickvd.enabled},
 * {@code notickvd.maxConcurrentChunkLoads}, {@code notickvd.compatibilityMode},
 * {@code notickvd.enableExtRenderDistanceProtocol},
 * {@code notickvd.ensureChunkCorrectness}). The fields below keep the
 * upstream names/shapes for transcribed callers; {@link #init()} refreshes
 * them from the loaded {@link SuperChunkConfig}.
 *
 * <p>Mixin application happens before preInit loads the config, so the
 * plugin gate uses {@link #peekEnabled()} /
 * {@link #peekEnableExtRenderDistanceProtocol()}, which read the same
 * properties file directly (defaults when absent/unparsable). Runtime code
 * uses {@link #isEnabled()} / the refreshed fields once a loader exists.
 */
public final class Config {

    private Config() {
    }

    /** Upstream default: global executor parallelism + 1. */
    private static int defaultMaxConcurrentChunkLoads() {
        return SuperChunkConfig.defaultWorkerCount() + 1;
    }

    public static volatile boolean enabled = true;
    public static volatile int maxConcurrentChunkLoads = defaultMaxConcurrentChunkLoads();
    public static volatile boolean compatibilityMode = true;
    public static volatile boolean enableExtRenderDistanceProtocol = true;
    public static volatile boolean ensureChunkCorrectness = false;

    /** Upstream sanity cap for the extended render distance protocol. */
    public static final int maxViewDistance = 1 << 16;

    /** Refresh the runtime fields from the loaded 1.12.2 config. */
    public static synchronized void init() {
        SuperChunkConfig cfg = SuperChunkMod.config();
        enabled = cfg.noTickVdEnabled();
        maxConcurrentChunkLoads = cfg.noTickVdMaxConcurrentChunkLoads();
        compatibilityMode = cfg.noTickVdCompatibilityMode();
        enableExtRenderDistanceProtocol = cfg.noTickVdEnableExtRenderDistanceProtocol();
        ensureChunkCorrectness = cfg.noTickVdEnsureChunkCorrectness();
    }

    /** Runtime enabled check; refreshes from SuperChunkConfig first. */
    public static boolean isEnabled() {
        init();
        return enabled;
    }

    // --- Pre-preInit peek used by the mixin plugin gate ---

    private static volatile Boolean peekedEnabled;
    private static volatile Boolean peekedExtProtocol;

    public static boolean peekEnabled() {
        Boolean v = peekedEnabled;
        if (v == null) {
            v = peekBool("notickvd.enabled", true);
            peekedEnabled = v;
        }
        return v;
    }

    public static boolean peekEnableExtRenderDistanceProtocol() {
        Boolean v = peekedExtProtocol;
        if (v == null) {
            v = peekBool("notickvd.enableExtRenderDistanceProtocol", true);
            peekedExtProtocol = v;
        }
        return v;
    }

    private static boolean peekBool(String key, boolean def) {
        Properties props = peekProperties();
        if (props == null) {
            return def;
        }
        String raw = props.getProperty(key);
        if (raw == null || raw.trim().isEmpty()) {
            return def;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    private static volatile Properties peekedProperties;
    private static volatile boolean peekTried;

    private static Properties peekProperties() {
        if (!peekTried) {
            peekTried = true;
            // Note (1.12.2): the config directory is resolved relative to the
            // launch working directory here because FML's Loader is not yet
            // usable at mixin-application time. Integration stage should
            // pass event.getModConfigurationDirectory() through instead.
            Path path = Paths.get("config", "superchunk.properties");
            if (Files.isRegularFile(path)) {
                Properties props = new Properties();
                try (InputStream in = Files.newInputStream(path)) {
                    props.load(in);
                    peekedProperties = props;
                } catch (IOException ignored) {
                    peekedProperties = null;
                }
            }
        }
        return peekedProperties;
    }
}
