// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

// NO 1.12.2 EQUIVALENT: 1.12.2 Chunk has no updateBlockEntityTicker lambda,
// no RebindableTickingBlockEntityWrapper and no addBlockEntityTicker call.
// The sleeping wrapper is therefore never bound from Chunk; sleeping is
// driven by the per-TileEntity update() HEAD guard instead
// (see SleepingBlockEntity#lithium$shouldSkipTick). Mixin NOT registered.
// Upstream original (kept for reference):
/*
import dev.superchunk.net.caffeinemc.mods.lithium.common.block.entity.SleepingBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(LevelChunk.class)
public class LevelChunkMixin {
    @Inject(method = { "method_31719", "lambda$updateBlockEntityTicker$6" },
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addBlockEntityTicker(Lnet/minecraft/world/level/block/entity/TickingBlockEntity;)V"),
            locals = LocalCapture.CAPTURE_FAILHARD)
    private void setBlockEntityTickingOrder(BlockEntity blockEntity, BlockEntityTicker<?> blockEntityTicker, BlockPos pos,
            @Coerce Object wrappedBlockEntityTickInvoker, CallbackInfoReturnable<?> cir,
            TickingBlockEntity blockEntityTickInvoker, @Coerce Object wrappedBlockEntityTickInvoker2) {
        if (blockEntity instanceof SleepingBlockEntity sleepingBlockEntity) {
            sleepingBlockEntity.lithium$setTickWrapper((WrappedBlockEntityTickInvokerAccessor) wrappedBlockEntityTickInvoker2);
        }
    }
    // second @Inject on RebindableTickingBlockEntityWrapper#rebind identical in shape
}
*/
public class LevelChunkMixin {
}
