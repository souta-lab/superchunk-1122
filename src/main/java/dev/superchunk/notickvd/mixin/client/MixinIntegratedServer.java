package dev.superchunk.notickvd.mixin.client;

import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 transcription of upstream
 * {@code notickvd.mixin.client.MixinIntegratedServer}.
 *
 * <p>Upstream hooked {@code IntegratedServer.tickServer} after the pause
 * loop and, for each player, paused connection flushing, pumped the chunk
 * sender, and resumed flushing - flushing no-tick chunks to a single-player
 * client even while the integrated server was paused/otherwise not sending.
 *
 * <p>TODO(1122): 1.12.2 {@code NetHandlerPlayServer} has no chunk-sender
 * batching API (no suspendFlushing/sendNextChunks/resumeFlushing); chunk
 * data is sent synchronously by PlayerChunkMapEntry.sendToPlayers during
 * updateChunks. The upstream loop therefore has no 1.12.2 body; retained as
 * the hook point (after the integrated tick) if a batched sender is ever
 * introduced. Upstream also extended MinecraftServer with a 1.21-only
 * constructor signature, which has no 1.12.2 meaning and is dropped.
 */
@Mixin(IntegratedServer.class)
public abstract class MixinIntegratedServer {

    @Shadow
    public abstract PlayerList getPlayerList();

    @Inject(method = "tick", at = @At("RETURN"), require = 0)
    private void superchunk$afterTick(CallbackInfo ci) {
        // TODO(1122): upstream per-player loop was:
        //   for (ServerPlayer p : getPlayerList().getPlayers()) {
        //       p.connection.suspendFlushing();
        //       p.connection.chunkSender.sendNextChunks(p);
        //       p.connection.resumeFlushing();
        //   }
        // No batched chunk sender exists in 1.12.2 (see class Javadoc).
        MinecraftServer server = (MinecraftServer) (Object) this;
        if (server != null && this.getPlayerList() != null) {
            // Hook retained; intentionally no sending work here yet.
        }
    }
}
