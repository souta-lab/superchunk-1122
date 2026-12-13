package dev.superchunk.notickvd;

import dev.superchunk.notickvd.common.Config;

/**
 * 1.12.2 transcription of upstream {@code notickvd.ModuleEntryPoint}.
 *
 * <p>Upstream read {@code noTickViewDistance.enabled} through C2ME's
 * ConfigSystem as a static final. Here the flag lives in the unified 1.12.2
 * {@code superchunk.properties} ({@code notickvd.enabled}, see
 * {@code dev.superchunk.config.SuperChunkConfig}); it is exposed as a
 * refreshing accessor because the 1.12.2 config file is only loaded in
 * preInit, after mixin application.
 */
public final class ModuleEntryPoint {

    private ModuleEntryPoint() {
    }

    /** Whether no-tick view distance is enabled ({@code notickvd.enabled}). */
    public static boolean isEnabled() {
        return Config.isEnabled();
    }

    static {
        Config.init();
    }
}
