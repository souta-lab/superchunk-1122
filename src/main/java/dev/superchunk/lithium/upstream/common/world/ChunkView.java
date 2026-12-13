package dev.superchunk.lithium.upstream.common.world;

import net.minecraft.world.chunk.Chunk;

public interface ChunkView {

    Chunk lithium$getLoadedChunk(int chunkX, int chunkZ);
}
