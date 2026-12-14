package dev.superchunk.mixin.lithium.blockentityticking.support_cache;

import dev.superchunk.lithium.common.world.blockentity.SupportCache;
import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 port of Lithium's block-entity support cache.
 *
 * <p>In 1.12.2, {@code Chunk#addTileEntity} calls {@code setWorld(world)} BEFORE
 * {@code setPos(pos)}, and during worldgen the chunk is not yet published in
 * {@code ChunkProviderServer}. Eagerly querying {@code world.getBlockState(pos)}
 * inside {@code setWorld} would both read {@code BlockPos.ORIGIN} (wrong block) and
 * trigger a re-entrant chunk load / deadlock. Instead, invalidate the cached state
 * on {@code setWorld}/{@code setPos}/{@code updateContainingBlockInfo} and compute
 * lazily in {@link #lithium$isSupported()} only when the block's chunk is loaded.
 */
@Mixin(TileEntity.class)
public abstract class BlockEntityMixin implements SupportCache {

    @Shadow
    public abstract World getWorld();

    @Shadow
    public abstract BlockPos getPos();

    @Shadow
    public abstract Block getBlockType();

    // 0 = uncomputed, 1 = supported, -1 = unsupported
    @Unique
    private byte superchunk$supportState;

    @Inject(method = "setWorld", at = @At("RETURN"))
    private void superchunk$invalidateOnSetWorld(World world, CallbackInfo ci) {
        this.superchunk$supportState = 0;
    }

    @Inject(method = "setPos", at = @At("RETURN"))
    private void superchunk$invalidateOnSetPos(BlockPos posIn, CallbackInfo ci) {
        this.superchunk$supportState = 0;
    }

    @Inject(method = "updateContainingBlockInfo", at = @At("RETURN"))
    private void superchunk$invalidateOnBlockInfoUpdate(CallbackInfo ci) {
        this.superchunk$supportState = 0;
    }

    @Override
    public boolean lithium$isSupported() {
        byte state = this.superchunk$supportState;
        if (state != 0) {
            return state > 0;
        }
        boolean supported = this.superchunk$computeSupported();
        this.superchunk$supportState = (byte) (supported ? 1 : -1);
        return supported;
    }

    @Unique
    private boolean superchunk$computeSupported() {
        World world = this.getWorld();
        BlockPos pos = this.getPos();
        if (world == null || pos == null || !world.isBlockLoaded(pos)) {
            return false;
        }
        return world.getBlockState(pos).getBlock() == this.getBlockType();
    }
}
