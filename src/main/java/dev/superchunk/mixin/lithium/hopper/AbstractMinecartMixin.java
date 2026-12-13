// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import dev.superchunk.lithium.hopper.EntityAccessor;
import dev.superchunk.lithium.upstream.common.tracking.entity.ToggleableMovementTracker;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.inventory.IInventory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 mapping: AbstractMinecart#moveAlongTrack(BlockPos, IBlockState) exists with the same
 * purpose. EntityInLevelCallback/levelCallback has no 1.12.2 equivalent (no EntitySection
 * movement tracking); the ToggleableMovementTracker branch is kept against EntityAccessor's
 * TODO field and must be re-wired by the tracking category. Vec3 -> Vec3d, position() -> getPositionVector().
 * TODO(verify): injection points (moveAlongTrack HEAD/RETURN), movement-tracker wiring.
 */
@Mixin(EntityMinecart.class)
public abstract class AbstractMinecartMixin extends Entity {

    protected AbstractMinecartMixin(net.minecraft.world.World world) {
        super(world);
    }

    // getPositionVector() is inherited from Entity (this mixin extends
    // Entity): the @Shadow declaration that stood here produced no refmap
    // entry and failed attach at runtime (integration stage-3 run B,
    // 2026-12-13), so the inherited method is called directly.

    private Vec3d beforeMoveOnRailPos;
    private int beforeMoveOnRailNotificationMask;

    @Inject(method = "moveAlongTrack", at = @At("HEAD"), require = 0)
    private void superchunk$avoidNotifyingMovementListeners(BlockPos pos, IBlockState state, CallbackInfo ci) {
        if (this instanceof IInventory) {
            this.beforeMoveOnRailPos = this.getPositionVector();
            Object changeListener = ((EntityAccessor) this).getChangeListener();
            if (changeListener instanceof ToggleableMovementTracker) { ToggleableMovementTracker toggleableMovementTracker = (ToggleableMovementTracker) changeListener;
                this.beforeMoveOnRailNotificationMask = toggleableMovementTracker.lithium$setNotificationMask(0);
            }
        }
    }

    @Inject(method = "moveAlongTrack", at = @At("RETURN"), require = 0)
    private void superchunk$notifyMovementListeners(BlockPos pos, IBlockState state, CallbackInfo ci) {
        if (this instanceof IInventory) {
            Object changeListener = ((EntityAccessor) this).getChangeListener();
            if (changeListener instanceof ToggleableMovementTracker) { ToggleableMovementTracker toggleableMovementTracker = (ToggleableMovementTracker) changeListener;
                this.beforeMoveOnRailNotificationMask = toggleableMovementTracker.lithium$setNotificationMask(this.beforeMoveOnRailNotificationMask);

                if (this.beforeMoveOnRailPos != null && !this.beforeMoveOnRailPos.equals(this.getPositionVector())) {
                    toggleableMovementTracker.lithium$onMove();
                }
            }
            this.beforeMoveOnRailPos = null;
        }
    }
}
