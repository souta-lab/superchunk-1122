package dev.superchunk.lithium.common.world;

import net.minecraft.world.chunk.Chunk;

public interface ChunkView {

    Chunk lithium$getLoadedChunk(int chunkX, int chunkZ);
}
