package dev.superchunk.lithium.upstream.mixin.util.inventory_comparator_tracking;

import dev.superchunk.lithium.upstream.common.block.entity.inventory_change_tracking.InventoryChangeTracker;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking.ComparatorTracker;
import dev.superchunk.lithium.upstream.common.block.entity.inventory_comparator_tracking.ComparatorTracking;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(TileEntity.class)
public class BlockEntityMixin implements ComparatorTracker {
    //This mixin is meant for all block entities that also implement the inventory Inventory interface

    @Shadow
    @Nullable
    protected World world;
    @Shadow
    protected BlockPos pos;
    private static final byte UNKNOWN = (byte) -1;
    private static final byte COMPARATOR_PRESENT = (byte) 1;
    private static final byte COMPARATOR_ABSENT = (byte) 0;

    @Unique
    byte hasComparators;

    @Inject(
            method = "<init>",
            at = @At("RETURN")
    )
    private void init(CallbackInfo ci) {
        this.hasComparators = UNKNOWN;
    }

    @Override
    public void lithium$onComparatorAdded(EnumFacing direction, int offset) {
        byte hasComparators = this.hasComparators;
        if (direction.getAxis() != EnumFacing.Axis.Y && hasComparators != COMPARATOR_PRESENT && offset >= 1 && offset <= 2) {
            this.hasComparators = COMPARATOR_PRESENT;

            if (this instanceof InventoryChangeTracker) {
                ((InventoryChangeTracker) this).lithium$emitFirstComparatorAdded();
            }
        }
    }

    @Override
    public boolean lithium$hasAnyComparatorNearby() {
        if (this.hasComparators == UNKNOWN) {
            this.hasComparators = ComparatorTracking.findNearbyComparators(this.world, this.pos) ? COMPARATOR_PRESENT : COMPARATOR_ABSENT;
        }
        return this.hasComparators == COMPARATOR_PRESENT;
    }

    @Inject(method = "invalidate", at = @At("HEAD"))
    private void forgetNearbyComparators(CallbackInfo ci) {
        //Compatibility with mods that move block entities
        this.hasComparators = UNKNOWN;
    }
}
