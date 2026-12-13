package dev.superchunk.notickvd.mixin.ext_render_distance;

import dev.superchunk.notickvd.common.IRenderDistanceOverride;
import net.minecraft.network.NetHandlerLoginServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * 1.12.2 transcription of upstream
 * {@code ext_render_distance.MixinServerConfigurationNetworkHandler}
 * (target upstream: {@code ServerConfigurationPacketListenerImpl}).
 *
 * <p>Upstream stored the sticky override into the handler's
 * {@code ClientInformation} during the configuration phase and protected it
 * from the later client-information packet. 1.12.2 has no configuration
 * phase and no ClientInformation packet: login is
 * {@link NetHandlerLoginServer}, followed directly by play, and the ext
 * protocol payload arrives on the play handler instead (see
 * {@link MixinServerPlayNetworkHandler} and
 * {@code notickvd.common.ServerExtNetworking}).
 *
 * <p>TODO(1122): the configuration-phase half of the protocol cannot exist
 * in 1.12.2. The handler still implements {@link IRenderDistanceOverride}
 * and records the value, so a login-time payload would not be lost if the
 * channel is ever opened there; the sticky application point is the play
 * handler.
 */
@Mixin(NetHandlerLoginServer.class)
public abstract class MixinServerConfigurationNetworkHandler implements IRenderDistanceOverride {

    @Unique
    private boolean superchunk$hasRenderDistanceOverride = false;

    @Unique
    private int superchunk$renderDistanceOverride;

    @Override
    public void c2me_notickvd$setRenderDistance(int renderDistance) {
        this.superchunk$hasRenderDistanceOverride = true;
        this.superchunk$renderDistanceOverride = renderDistance;
        // TODO(1122): no synced client-options object to write into during
        // login in 1.12.2 (see class Javadoc); applied on the play handler.
    }

    /** Recorded override, or -1 when none was set. */
    public int superchunk$getRenderDistanceOverride() {
        return this.superchunk$hasRenderDistanceOverride ? this.superchunk$renderDistanceOverride : -1;
    }
}
