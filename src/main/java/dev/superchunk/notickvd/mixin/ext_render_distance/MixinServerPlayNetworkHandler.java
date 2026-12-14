package dev.superchunk.notickvd.mixin.ext_render_distance;

import dev.superchunk.notickvd.common.IRenderDistanceOverride;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 transcription of upstream
 * {@code ext_render_distance.MixinServerPlayNetworkHandler}
 * (target upstream: {@code ServerGamePacketListenerImpl}).
 *
 * <p>Upstream wrote the sticky override into the player's
 * {@code ClientInformation} (via a synced-options duck) and re-applied it
 * after every {@code handleClientInformation}, because vanilla resets view
 * distance from the client packet. 1.12.2 has no ClientInformation: the
 * client settings packet ({@code CPacketClientSettings}, handled by
 * {@code NetHandlerPlayServer.processClientSettings}) carries render
 * distance as a GUI setting, and the server's sending radius is the global
 * {@code PlayerChunkMap} view distance, not a per-player field.
 *
 * <p>Note (1.12.2): per-player render-distance application. The override is
 * recorded sticky here; consuming it requires per-player radius support in
 * the 1.12.2 sending path (PlayerChunkMapEntry listener ranges), which does
 * not exist yet and is not invented in this transcription. The log line and
 * the re-apply-on-settings-packet shape are retained.
 */
@Mixin(NetHandlerPlayServer.class)
public abstract class MixinServerPlayNetworkHandler implements IRenderDistanceOverride {

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-NoTickVD");

    @Shadow
    public EntityPlayerMP player;

    @Unique
    private boolean superchunk$hasRenderDistanceOverride = false;

    @Unique
    private int superchunk$renderDistanceOverride;

    @Override
    public void c2me_notickvd$setRenderDistance(int renderDistance) {
        this.superchunk$hasRenderDistanceOverride = true;
        this.superchunk$renderDistanceOverride = renderDistance;
        // Note (1.12.2): apply to the player's sending radius once per-player
        // radius exists in the 1.12.2 sending path (see class Javadoc).
        if (this.player != null) {
            SUPERCHUNK_LOGGER.info("{} render distance override recorded as {} (ext render distance)",
                    this.player.getName(), renderDistance);
        }
    }

    /** Recorded sticky override, or -1 when none was set. */
    public int superchunk$getRenderDistanceOverride() {
        return this.superchunk$hasRenderDistanceOverride ? this.superchunk$renderDistanceOverride : -1;
    }

    @Inject(method = "processClientSettings", at = @At("RETURN"), require = 0)
    private void superchunk$reapplyOverrideAfterClientSettings(CallbackInfo ci) {
        if (this.superchunk$hasRenderDistanceOverride) {
            // Note (1.12.2): re-apply the sticky override after the vanilla
            // settings packet (upstream restored the synced view distance
            // here). No per-player field to restore into yet.
            SUPERCHUNK_LOGGER.debug("re-applying sticky render distance {} after client settings",
                    this.superchunk$renderDistanceOverride);
        }
    }
}
