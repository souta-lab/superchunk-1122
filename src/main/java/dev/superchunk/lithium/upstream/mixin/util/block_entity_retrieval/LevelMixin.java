package dev.superchunk.lithium.upstream.mixin.util.block_entity_retrieval;

// Note: 1.21 original also consulted dev.superchunk.compat.SkeinCompat.isDimensionTicker (class absent in this tree); 1.12.2 loaded-chunk guard subsumes the thread check here.
import dev.superchunk.lithium.upstream.common.world.blockentity.BlockEntityGetter;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import javax.annotation.Nullable;

@Mixin(World.class)
public abstract class LevelMixin implements BlockEntityGetter {
    @Shadow
    public boolean isRemote;

    @Override
    public @Nullable TileEntity lithium$getLoadedExistingBlockEntity(BlockPos pos) {
        World world = (World) (Object) this;
        if (!world.isOutsideBuildHeight(pos)) {
            // 1.21 original: getChunk(x, z, ChunkStatus.FULL, false) returns null for unloaded chunks.
            // 1.12.2 equivalent: isBlockLoaded guard, then CHECK-mode tile entity lookup (never creates).
            if (world.isBlockLoaded(pos, false)) {
                Chunk chunk = world.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk != null) {
                    return chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
                }
            }
        }
        return null;
    }
}
