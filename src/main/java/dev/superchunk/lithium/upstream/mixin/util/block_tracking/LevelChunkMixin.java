package dev.superchunk.lithium.upstream.mixin.util.block_tracking;

import dev.superchunk.lithium.upstream.common.world.chunk.ChunkStatusTracker;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds chunk unload into {@link ChunkStatusTracker} (the upstream
 * LevelChunkMixin role). This is what makes
 * {@code ChunkSectionChangeCallback.init()}'s unload callback reachable:
 * when a server chunk unloads, its per-section change callbacks are removed
 * from the world data and their trackers are invalidated.
 */
@Mixin(Chunk.class)
public abstract class LevelChunkMixin {

    @Shadow
    private World world;

    @Shadow
    public int x;

    @Shadow
    public int z;

    @Inject(method = "onUnload", at = @At("HEAD"))
    private void superchunk$onChunkInaccessible(CallbackInfo ci) {
        if (this.world instanceof WorldServer) {
            ChunkStatusTracker.onChunkInaccessible((WorldServer) this.world, new ChunkPos(this.x, this.z));
        }
    }
}
