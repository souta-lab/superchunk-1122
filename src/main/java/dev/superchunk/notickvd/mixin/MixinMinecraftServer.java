package dev.superchunk.notickvd.mixin;

import dev.superchunk.notickvd.common.ChunkTicketManagerExtension;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * 1.12.2 transcription of upstream {@code notickvd.mixin.MixinMinecraftServer}:
 * close every world's no-tick system when the server stops. Upstream hooked
 * the "Saving worlds" log line inside {@code stopServer}; the 1.12.2
 * equivalent anchor is the head of {@code stopServer} itself.
 */
@Mixin(MinecraftServer.class)
public abstract class MixinMinecraftServer {

    @Shadow
    public List<WorldServer> worlds;

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void superchunk$stopNoTickVD(CallbackInfo ci) {
        for (WorldServer world : this.worlds) {
            // TODO(1122): MixinChunkTicketManager is DETACHED (the 1.21 ticket
            // system has no 1.12.2 counterpart), so PlayerChunkMap does not
            // currently implement ChunkTicketManagerExtension; guard the cast
            // instead of assuming it. Revert to the direct call when a live
            // mixin implements the extension again.
            Object playerChunkMap = world.getPlayerChunkMap();
            if (playerChunkMap instanceof ChunkTicketManagerExtension) {
                ((ChunkTicketManagerExtension) playerChunkMap).c2me$closeNoTickVD();
            }
        }
    }
}
