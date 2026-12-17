package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;

/**
 * census301 issue 1 guard (q-superchunk-port-0357): {@code saveChunk} is
 * the single choke point where a live {@link Chunk} becomes an NBT
 * snapshot — autosave, unload saves and the shutdown save all pass
 * through it, and the parallel drain
 * ({@code AsyncSerializationManager}) only writes snapshots this method
 * already produced. Under the ChunkSystem a chunk is visible in
 * {@code loadedChunks} from the ACCESSIBLE stage, before POPULATED runs,
 * so a save that lands first persists {@code TerrainPopulated=0}.
 *
 * <p>At HEAD of {@code saveChunk}, an unpopulated chunk first drives its
 * own populate to completion (demand + helping the scheduler from this
 * thread, bounded by {@link #POPULATE_WAIT_MS}). If populate still has
 * not completed at the deadline the save proceeds unchanged: the guard
 * must never hang a save or silently drop a chunk.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class PopulatedSaveGuardMixin {

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-ChunkIO");
    private static final long POPULATE_WAIT_MS = 30_000L;
    private static final java.util.concurrent.atomic.AtomicLong WAITS =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong TIMEOUTS =
            new java.util.concurrent.atomic.AtomicLong();

    @Inject(method = "saveChunk", at = @At("HEAD"))
    private void superchunk$awaitPopulatedBeforeSave(World world, Chunk chunk,
                                                     CallbackInfo ci) throws IOException {
        if (chunk == null || chunk.isTerrainPopulated()) {
            return;
        }
        if (!SuperChunkMod.config().chunkSystemEnabled() || !(world instanceof WorldServer)) {
            return;
        }
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        ChunkSystem system = ChunkSystem.getOrCreateForSpawn(provider);
        if (system == null) {
            return;
        }
        WAITS.incrementAndGet();
        boolean populated = system.awaitPopulated(chunk.x, chunk.z, POPULATE_WAIT_MS);
        if (!populated) {
            TIMEOUTS.incrementAndGet();
            SUPERCHUNK_LOGGER.warn(
                    "PopulatedSaveGuard: chunk {},{} still unpopulated after {}ms wait; saving as-is (timeouts={})",
                    chunk.x, chunk.z, POPULATE_WAIT_MS, TIMEOUTS.get());
        }
    }

    private static long guardWaits() {
        return WAITS.get();
    }

    private static long guardTimeouts() {
        return TIMEOUTS.get();
    }
}
