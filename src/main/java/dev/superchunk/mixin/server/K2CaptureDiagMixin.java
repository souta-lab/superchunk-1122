package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkDiag;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * K2 capture instrumentation, Probe 2 (q-superchunk-port-0513; design
 * qp-sc0510-1032 section 4).
 *
 * <p>Non-cancelling HEAD probe on {@code World.removeEntityDangerously}:
 * the duplicate-UUID deletion inside {@code WorldServer.canAddEntity}
 * is a mid-body branch of a private method, which is brittle to inject
 * across the RFG/SRG mapping; the deletion call itself is the same
 * event, and {@link SuperChunkDiag#recordK2RemoveEntityDangerously}
 * classifies it by walking the current stack (via loadEntities /
 * canAddEntity, via Chunk.onLoad, off-thread or not). Diagnostic only:
 * this mixin never alters the call.
 */
@Mixin(World.class)
public abstract class K2CaptureDiagMixin {

    @Inject(method = "removeEntityDangerously", at = @At("HEAD"))
    private void superchunk$k2CaptureRemoveEntityDangerously(Entity entity, CallbackInfo ci) {
        boolean offThread = false;
        if ((Object) this instanceof WorldServer) {
            MinecraftServer srv = ((WorldServer) (Object) this).getMinecraftServer();
            offThread = srv != null && !srv.isCallingFromMinecraftThread();
        }
        SuperChunkDiag.recordK2RemoveEntityDangerously(offThread,
                entity == null ? null : entity.getUniqueID());
    }
}
