package dev.superchunk.lithium.upstream.mixin.world.inline_block_access;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

// 1.12.2 adaptation: LevelChunk -> Chunk, LevelChunkSection -> ExtendedBlockStorage.
// 1.21's second half (getFluidState overwrite) has no equivalent: 1.12.2 Chunk has no
// fluid-state accessor and IBlockState has no fluid state, so only the block-state
// overwrite is kept. The vanilla 1.12.2 Chunk#getBlockState(int,int,int) also carries
// a WorldType.DEBUG_ALL_BLOCK_STATES special case and a crash-report wrapper; the
// overwrite drops both, mirroring upstream's inlining intent (debug world type is a
// dev-only feature and loses its per-coordinate block display under this patch).
@Mixin(value = Chunk.class, priority = 500)
public abstract class LevelChunkMixin {

    private static final IBlockState DEFAULT_BLOCK_STATE = Blocks.AIR.getDefaultState();

    /**
     * @reason Reduce method size to help the JVM inline
     * @author JellySquid
     */
    @Overwrite
    public IBlockState getBlockState(BlockPos pos) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();

        if (y >= 0 && (y >> 4) < 16) {
            ExtendedBlockStorage[] storageArray = ((Chunk) (Object) this).getBlockStorageArray();
            ExtendedBlockStorage storage = storageArray[y >> 4];

            // NULL_BLOCK_STORAGE is null in 1.12.2; an all-air storage returns AIR
            // from get(int,int,int) anyway, so no isEmpty check is needed here
            // (the 1.21 cave_air/MC-232360 caveat does not exist pre-1.13).
            if (storage != null) {
                return storage.get(x & 15, y & 15, z & 15);
            }
        }

        return DEFAULT_BLOCK_STATE;
    }
}
