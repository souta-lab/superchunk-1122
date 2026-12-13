package dev.superchunk.lithium.upstream.common.world;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

public interface ChunkRandomSource {
    /**
     * Alternative implementation of {@link World#getBlockRandomPos(int, int, int, int)} which does not allocate
     * a new {@link BlockPos}.
     */
    void lithium$getRandomPosInChunk(int x, int y, int z, int mask, BlockPos.MutableBlockPos out);
}
