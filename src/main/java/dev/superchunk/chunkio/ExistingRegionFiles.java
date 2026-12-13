package dev.superchunk.chunkio;

import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

import java.io.DataInputStream;
import java.io.File;

/**
 * ExistingRegionFiles (q-superchunk-port-0240): the 1.12.2 form of upstream
 * SuperChunk's {@code ExistingRegionFiles} (census C, q-superchunk-port-0238 §5).
 *
 * <p>Vanilla 1.12.2's chunk-read path, {@code AnvilChunkLoader.loadChunk__Async},
 * calls {@code RegionFileCache.getChunkInputStream}, which goes through
 * {@code createOrLoadRegionFile} and therefore constructs a {@code RegionFile}
 * even when the {@code .mca} file does not exist — and {@code RegionFile}'s
 * constructor opens the file {@code "rw"}, creating an empty region file on
 * disk as a side effect of a pure read. A region file that does not exist
 * holds no chunks, so the read can answer "not on disk" ({@code null}, which
 * {@code loadChunk__Async} already handles by returning {@code null}) without
 * creating anything. Only the write path creates region files.
 *
 * <p>1.12.2 already ships the lookup this needs:
 * {@code RegionFileCache.getRegionFileIfExists} returns the open instance or
 * opens the file only when it exists on disk, and {@code null} otherwise.
 * This class is the thin read adapter over it. Thread-safety: the cache
 * methods are {@code synchronized} and {@code RegionFile.getChunkDataInputStream}
 * is {@code synchronized} in the patched sources, so this is safe from any
 * thread that may call {@code loadChunk}.
 *
 * <p>Stand-down: this lives in the chunkio mixin group, so the plugin's
 * UniversalTweaks / CubicChunks stand-downs cover it, and the
 * {@code chunkio.existingRegionLookup} config toggle (default true) restores
 * the exact vanilla behaviour.
 */
public final class ExistingRegionFiles {

    private ExistingRegionFiles() {
    }

    /**
     * Opens the saved-chunk stream for {@code (chunkX, chunkZ)} without ever
     * creating a region file. Returns {@code null} when the region file is
     * neither open nor present on disk, or when the chunk is not saved in it
     * (same contract as {@code RegionFileCache.getChunkInputStream} for an
     * unsaved chunk).
     */
    public static DataInputStream openChunkForRead(File worldDir, int chunkX, int chunkZ) {
        RegionFile regionFile = RegionFileCache.getRegionFileIfExists(worldDir, chunkX, chunkZ);
        if (regionFile == null) {
            return null;
        }
        return regionFile.getChunkDataInputStream(chunkX & 31, chunkZ & 31);
    }
}
