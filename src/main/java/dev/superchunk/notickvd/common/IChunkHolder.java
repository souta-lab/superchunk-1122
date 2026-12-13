package dev.superchunk.notickvd.common;

import net.minecraft.world.chunk.Chunk;

/**
 * 1.12.2 transcription: upstream {@code LevelChunk} is {@link Chunk} here.
 * Implemented on the 1.12.2 chunk holder ({@code PlayerChunkMapEntry}).
 */
public interface IChunkHolder {

    Chunk getAccessibleChunk();
}
