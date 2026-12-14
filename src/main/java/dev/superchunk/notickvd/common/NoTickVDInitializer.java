package dev.superchunk.notickvd.common;

import dev.superchunk.notickvd.ModuleEntryPoint;

/**
 * 1.12.2 transcription of upstream {@code notickvd.common.NoTickVDInitializer}.
 *
 * <p>Upstream was a Fabric ModInitializer that additionally checked
 * {@code ModStatuses.fabric_networking_api_v1}. 1.12.2/Forge always provides
 * the simple-networking API used by {@link ServerExtNetworking}, so that
 * availability check has no counterpart and is dropped here.
 *
 * <p>Note (1.12.2): wiring from the 1.12.2 mod entry point
 * ({@code SuperChunkMod} preInit/server-start) is integration-stage work;
 * this transcription deliberately does not modify SuperChunkMod.
 */
public class NoTickVDInitializer {

    public static void init() {
        if (ModuleEntryPoint.isEnabled() && Config.enableExtRenderDistanceProtocol) {
            ServerExtNetworking.registerListeners();
        }
    }
}
