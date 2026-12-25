package dev.superchunk.mixin.server;

import dev.superchunk.server.PendingChunkActivations;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drain point for Layer 1 of the K2 fix (q-superchunk-port-0512;
 * design qp-sc0510-1032 section 3.1): at the head of
 * {@code WorldServer.tick}, on the server thread only, pending chunk
 * activations offered by the ChunkSystem dormant branch (Site A) and
 * the prefetch consumption branch (Site C) run their
 * {@code Chunk.onLoad()} then {@code populate()} in vanilla order.
 *
 * <p>Activation is drained before the entity-load queue of
 * {@code EntityLoadDeferMixin} conceptually (a chunk's {@code onLoad}
 * may itself reach {@code loadEntities}); mixin application order is
 * not relied on for correctness — an {@code onLoad} during this drain
 * runs on the server thread either way, so the Layer 2 defer never
 * re-triggers for it.
 */
@Mixin(WorldServer.class)
public abstract class ChunkActivationDeferMixin {

    @Inject(method = "tick", at = @At("HEAD"))
    private void superchunk$drainPendingActivations(CallbackInfo ci) {
        WorldServer world = (WorldServer) (Object) this;
        MinecraftServer srv = world.getMinecraftServer();
        if (srv != null && !srv.isCallingFromMinecraftThread()) {
            return;
        }
        PendingChunkActivations pending = PendingChunkActivations.peek(world);
        if (pending != null && !pending.isEmpty()) {
            pending.drain(world);
        }
    }
}
