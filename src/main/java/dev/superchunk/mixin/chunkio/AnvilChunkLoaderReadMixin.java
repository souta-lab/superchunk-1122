package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.ExistingRegionFiles;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.RegionFileCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.DataInputStream;
import java.io.File;

/**
 * ExistingRegionFiles wiring (q-superchunk-port-0240): redirects the single
 * region-file read inside {@code AnvilChunkLoader.loadChunk__Async} so that
 * reading a chunk from a region that was never written does not create an
 * empty {@code r.x.z.mca} on disk (see {@link ExistingRegionFiles}).
 * Semantics are unchanged: a missing region answers {@code null}, exactly
 * what {@code loadChunk__Async} already returns for an unsaved chunk.
 * Gated by {@code chunkio.existingRegionLookup} (default true); with the
 * toggle off the vanilla {@code getChunkInputStream} call runs untouched.
 * Part of the chunkio group, so the plugin's UniversalTweaks / CubicChunks
 * stand-downs apply.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderReadMixin {

    @Redirect(method = "loadChunk__Async",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/chunk/storage/RegionFileCache;getChunkInputStream(Ljava/io/File;II)Ljava/io/DataInputStream;"),
            require = 1)
    private DataInputStream superchunk$existingRegionRead(File worldDir, int chunkX, int chunkZ) {
        if (!SuperChunkMod.config().existingRegionLookup()) {
            return RegionFileCache.getChunkInputStream(worldDir, chunkX, chunkZ);
        }
        return ExistingRegionFiles.openChunkForRead(worldDir, chunkX, chunkZ);
    }
}
