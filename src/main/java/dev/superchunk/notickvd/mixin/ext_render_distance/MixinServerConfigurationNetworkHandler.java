// DETACHED (q-0247 notickvd compile fix, 2026-12-13): 1.21 ServerConfigurationPacketListenerImpl and the configuration phase / ClientInformation packet do not exist in 1.12.2: login (net.minecraft.server.network.NetHandlerLoginServer) is followed directly by play, and the ext render-distance payload is handled on the play handler (MixinServerPlayNetworkHandler / ServerExtNetworking), so there is no configuration-phase handler to attach the sticky override to.
// TODO(1122): this mixin is not registered in mixins.superchunk.notickvd.json
// and carries no live code. The pre-detach transcription is preserved in git
// history (integrate/full-port-1213 @ f282547) and in the upstream SuperChunk
// repository; revive it only against a real 1.12.2 injection point.
package dev.superchunk.notickvd.mixin.ext_render_distance;

public abstract class MixinServerConfigurationNetworkHandler {
}
