// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.support_cache;

import dev.superchunk.lithium.upstream.common.world.blockentity.SupportCache;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// TODO(verify): SupportCache is an external dependency (upstream
// common/world/blockentity/SupportCache), not in this category's scope.
// 1.21 BlockEntity(BlockEntityType,BlockPos,BlockState) + setBlockState
// caching of BlockEntityType#isValid(state) has no 1.12.2 counterpart:
// TileEntity has no cached state and no type-validity notion
// (getBlockType() is derived from the world state). The cached boolean is
// therefore recomputed live in lithium$isSupported() from
// world.getBlockState(pos).getBlock() == getBlockType(), and refreshed on
// setWorld RETURN. Field kept to mirror upstream shape.
@Mixin(TileEntity.class)
public abstract class BlockEntityMixin implements SupportCache {

    // q-0263: the mixin AP rejects a mixin extending its own target, and TileEntity
    // has no intermediate superclass to extend instead; the three TileEntity methods
    // used below are therefore declared as @Shadow.
    @org.spongepowered.asm.mixin.Shadow
    public abstract World getWorld();

    @org.spongepowered.asm.mixin.Shadow
    public abstract net.minecraft.util.math.BlockPos getPos();

    @org.spongepowered.asm.mixin.Shadow
    public abstract net.minecraft.block.Block getBlockType();

    @Unique
    private boolean supportTestResult;

    @Inject(method = "setWorld", at = @At("RETURN"))
    private void superchunk$updateSupportCache(World world, CallbackInfo ci) {
        this.supportTestResult = this.computeSupported();
    }

    @Override
    public boolean lithium$isSupported() {
        return this.supportTestResult;
    }

    @Unique
    private boolean computeSupported() {
        World world = this.getWorld();
        if (world == null || this.getPos() == null) {
            return false;
        }
        return world.getBlockState(this.getPos()).getBlock() == this.getBlockType();
    }
}
