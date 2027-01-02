package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pre-submits the 25x25 spawn chunk grid into {@link ChunkSystem} at the start
 * of {@link MinecraftServer#initialWorldChunkLoad()} so all CPU workers
 * generate the spawn region in parallel instead of one chunk at a time.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerSpawnMixin {

    @Inject(method = "initialWorldChunkLoad",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/WorldServer;getSpawnPoint()Lnet/minecraft/util/math/BlockPos;",
                    shift = At.Shift.AFTER))
    private void superchunk$prewarmSpawnGrid(CallbackInfo ci) {
        if (!SuperChunkMod.config().chunkSystemEnabled()) {
            return;
        }
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return;
        }
        ChunkProviderServer provider = overworld.getChunkProvider();
        if (provider == null) {
            return;
        }
        BlockPos spawn = overworld.getSpawnPoint();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system == null) {
            provider.provideChunk((spawn.getX() - 192) >> 4, (spawn.getZ() - 192) >> 4);
            system = ChunkSystem.getOrCreateForSpawn(provider);
        }
        if (system != null) {
            system.prewarmSpawnGrid(spawn.getX(), spawn.getZ());
        } else {
            ChunkSystem.endSpawnPositionInit(overworld);
        }
    }

    /**
     * q-superchunk-port-0713: before {@code initialWorldChunkLoad} returns
     * (and therefore before the caller logs {@code Done} and the first
     * server tick runs), wait until the prewarmed spawn grid has completed
     * POPULATED. Without this wait, populate finished during post-Done
     * ticking / shutdown drain and random ticks on already-loaded frontier
     * chunks diverged between runs (q-0712 RESULT §3.2/§5).
     */
    @Inject(method = "initialWorldChunkLoad", at = @At("RETURN"))
    private void superchunk$endSpawnPrewarmHold(CallbackInfo ci) {
        WorldServer overworld = DimensionManager.getWorld(0);
        if (overworld == null) {
            return;
        }
        ChunkSystem.endSpawnPositionInit(overworld);
        if (!SuperChunkMod.config().chunkSystemEnabled()) {
            return;
        }
        ChunkProviderServer provider = overworld.getChunkProvider();
        if (provider == null) {
            return;
        }
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system != null) {
            BlockPos spawn = overworld.getSpawnPoint();
            system.awaitSpawnGridPopulated(spawn.getX(), spawn.getZ(), 180_000L);
            // q-superchunk-port-0714: the grid wait does not cover the
            // populate-dependency frontier ring outside the grid; those
            // holders finished POPULATED only during the post-Done tick
            // window in q-0713 (diag 625 -> stopping 628) and produced the
            // remaining frontier Class A diffs. Wait for every outstanding
            // POPULATED demand as well, bounded at 60s.
            system.awaitDemandedPopulated(60_000L);
        }
    }
}
