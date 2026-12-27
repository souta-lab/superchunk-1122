package dev.superchunk.mixin.lithium.hopper;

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
 * movement tracking), so the upstream ToggleableMovementTracker branch cannot be wired here:
 * there is no movement listener to mask or notify, and the branch is inert by construction
 * (wontfix-by-design, settled in bf8b149; see the HEAD handler below). Vec3 -> Vec3d,
 * position() -> getPositionVector().
 * Note (1.12.2): injection points (moveAlongTrack HEAD/RETURN); no movement-tracker wiring.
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
    // No beforeMoveOnRailNotificationMask field: upstream saved the listener's
    // notification mask here, but 1.12.2 has no movement listener whose mask
    // could be saved (see class Javadoc), so the field was dead state and has
    // been removed (q-superchunk-port-0625).

    @Inject(method = "moveAlongTrack", at = @At("HEAD"), require = 0)
    private void superchunk$avoidNotifyingMovementListeners(BlockPos pos, IBlockState state, CallbackInfo ci) {
        if (this instanceof IInventory) {
            this.beforeMoveOnRailPos = this.getPositionVector();
            // 1.12.2 has no EntityInLevelCallback / movement listener at all,
            // so there is never a ToggleableMovementTracker to mask. The
            // upstream ((EntityAccessor) this).getChangeListener() cast is
            // unimplementable here (nothing can implement the interface) and
            // crashed with ClassCastException in the stage-3 soak run
            // (2026-12-13); the branch is therefore inert by construction.
        }
    }

    @Inject(method = "moveAlongTrack", at = @At("RETURN"), require = 0)
    private void superchunk$notifyMovementListeners(BlockPos pos, IBlockState state, CallbackInfo ci) {
        if (this instanceof IInventory) {
            // See the HEAD handler: no movement listener exists in 1.12.2, so
            // there is nothing to unmask or notify; only the position scratch
            // is cleared.
            this.beforeMoveOnRailPos = null;
        }
    }
}
