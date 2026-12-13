package dev.superchunk.lithium.upstream.mixin.util.inventory_change_listening;

import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(TileEntity.class)
public class BlockEntityMixin {

    @Shadow
    @Nullable
    protected World world;

    @Inject(
            method = "invalidate",
            at = @At("RETURN")
    )
    private void updateStackListTracking(CallbackInfo ci) {
        if (this.world != null && !this.world.isRemote && this instanceof InventoryChangeTracker) {
            ((InventoryChangeTracker) this).lithium$emitRemoved();
        }
    }
}
