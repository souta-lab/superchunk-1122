package dev.superchunk.lithium.upstream.mixin.world.inline_block_access;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

// 1.12.2 adaptation: Level -> World, LevelChunk -> Chunk, LevelChunkSection ->
// ExtendedBlockStorage. 1.21's getFluidState height-limit redirect is dropped:
// 1.12.2 World has no getFluidState. The outside-build-height result is plain AIR
// (1.21 returned VOID_AIR, which does not exist in 1.12.2; vanilla World#getBlockState
// returns AIR there too). SectionPos.blockToSectionCoord is x >> 4.
@Mixin(World.class)
public abstract class LevelMixin {

    @Shadow
    public abstract Chunk getChunk(int i, int j);

    /**
     * @reason Reduce method size to help the JVM inline, Avoid excess height limit checks
     * @author 2No2Name
     */
    @Overwrite
    public IBlockState getBlockState(BlockPos pos) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();

        if (y < 0 || y >= 256) {
            return Blocks.AIR.getDefaultState();
        }

        Chunk worldChunk = this.getChunk(x >> 4, z >> 4);
        ExtendedBlockStorage[] storages = worldChunk.getBlockStorageArray();
        ExtendedBlockStorage storage = storages[y >> 4];

        // storage is null for never-allocated sections; EmptyChunk (client-side
        // unloaded chunk) has all-null storages, which lands here as AIR as well.
        if (storage == null || storage.isEmpty()) {
            return Blocks.AIR.getDefaultState();
        }
        return storage.get(x & 15, y & 15, z & 15);
    }
}
