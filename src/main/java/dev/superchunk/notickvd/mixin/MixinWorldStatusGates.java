package dev.superchunk.notickvd.mixin;

import dev.superchunk.lithium.blockentity.SleepingBlockEntity;
import dev.superchunk.notickvd.common.NoTickChunkStatus;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * q-superchunk-port-0277: EntityTicking seats of the notickvd status
 * separation (audit section 2-6). 1.12.2 has no per-chunk entity tick
 * list (World#updateEntities walks the global loaded-entity list), so the
 * separation is enforced at the two per-object tick funnels:
 *
 * <ul>
 *   <li>Entities: {@code World#updateEntityWithOptionalForce} with
 *       forceUpdate=true is the tick pass (the false calls are position /
 *       chunk-registration passes from setPosition/move and stay live, so
 *       a frozen entity's bookkeeping never desynchronizes). Players are
 *       never gated: a player's own chunk always has a player entry, and
 *       the explicit exemption keeps that invariant load-bearing-free.</li>
 *   <li>Tile entities: the {@code ITickable#update()} call inside
 *       {@code World#updateEntities}; a gated tile entity simply does not
 *       tick this pass (it stays in the tickable list for when a player
 *       entry appears).</li>
 * </ul>
 *
 * A frozen entity does not age, move, or interact — the upstream no-tick
 * semantics. Anything that needs the entity (a player approaching, a
 * teleport, a chunk transfer) either creates a player entry first or
 * goes through the ungated registration passes.
 */
@Mixin(World.class)
public abstract class MixinWorldStatusGates {

    @Inject(method = "updateEntityWithOptionalForce", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$gateNoTickEntityTick(Entity entity, boolean forceUpdate, CallbackInfo ci) {
        if (!forceUpdate || entity instanceof EntityPlayer || !entity.addedToChunk) {
            return;
        }
        World self = (World) (Object) this;
        if (NoTickChunkStatus.isNoTickOnly(self, entity.chunkCoordX, entity.chunkCoordZ)) {
            ci.cancel();
        }
    }

    @Redirect(method = "updateEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ITickable;update()V"), require = 0)
    private void superchunk$gateNoTickTileEntityTick(ITickable tickable) {
        if (tickable instanceof SleepingBlockEntity && ((SleepingBlockEntity) tickable).lithium$shouldSkipTick()) {
            return;
        }
        if (tickable instanceof TileEntity tileEntity) {
            World world = tileEntity.getWorld();
            if (world != null && NoTickChunkStatus.isNoTickOnly(world,
                    tileEntity.getPos().getX() >> 4, tileEntity.getPos().getZ() >> 4)) {
                return;
            }
        }
        tickable.update();
    }
}
