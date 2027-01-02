package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Holds {@link ChunkSystem}'s {@code POPULATED} dispatch during Overworld
 * {@link WorldServer#createSpawnPosition(WorldSettings)} until
 * {@link ChunkSystem#prewarmSpawnGrid(int, int)} registers the full 25x25
 * spawn grid in {@code prewarmedKeys} (q-superchunk-port-0711).
 *
 * <p>Without this hold, chunks probed during spawn-point search (e.g.
 * {@code (16..19, 9..10)}) dispatch {@code POPULATED} before
 * {@code prewarmSpawnGrid} runs, while {@code prewarmedKeys} is empty, letting
 * them populate ahead of their {@code PopulateOrder} predecessors.
 */
@Mixin(WorldServer.class)
public abstract class WorldServerSpawnInitMixin {

    @Inject(method = "createSpawnPosition", at = @At("HEAD"))
    private void superchunk$beginSpawnPositionInit(WorldSettings settings, CallbackInfo ci) {
        if (!SuperChunkMod.config().chunkSystemEnabled()) {
            return;
        }
        WorldServer self = (WorldServer) (Object) this;
        if (self.provider != null && self.provider.getDimension() == 0) {
            ChunkSystem.beginSpawnPositionInit(self);
        }
    }
}
