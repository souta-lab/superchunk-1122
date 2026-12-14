package dev.superchunk.mixin.server;

import net.minecraft.block.Block;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Prevents {@code IllegalStateException: TickNextTick list out of synch} in
 * {@link WorldServer#tickUpdates(boolean)} when worker threads
 * ({@code ChunkSystem} disk loads via {@code AnvilChunkLoader#loadChunk__Async}
 * or parallel {@code Chunk#populate}) schedule or query block ticks concurrently
 * with the server tick thread.
 *
 * <p>Vanilla {@link WorldServer} stores scheduled ticks in an unsynchronized
 * {@code HashSet} + {@code TreeSet} pair and {@link NextTickListEntry} assigns
 * its tie-breaker ID via a non-atomic static {@code long++}. Mutating or
 * reading those structures off the server thread can desynchronize the two sets
 * (duplicate {@code tickEntryID} causing {@code TreeSet.add} to return
 * {@code false} while {@code HashSet.add} returns {@code true}, or concurrent
 * structural corruption).
 *
 * <p>All off-thread {@code updateBlockTick} / {@code scheduleBlockUpdate} calls
 * are queued lock-free and drained on the server thread before
 * {@code tickUpdates}, {@code getPendingBlockUpdates}, or {@code isUpdateScheduled}
 * touches the tick sets, keeping {@code pendingTickListEntries*} strictly
 * server-thread-confined without any lock-order inversion against {@code genLock}.
 */
@Mixin(WorldServer.class)
public abstract class WorldServerTickSyncMixin {

    @Shadow
    public abstract void updateBlockTick(BlockPos pos, Block blockIn, int delay, int priority);

    @Shadow
    public abstract void scheduleBlockUpdate(BlockPos pos, Block blockIn, int delay, int priority);

    @Unique
    private final Queue<SuperChunkPendingTickOp> superchunk$offThreadTickQueue =
            new ConcurrentLinkedQueue<SuperChunkPendingTickOp>();

    @Unique
    private boolean superchunk$drainingOffThreadTicks;

    @Unique
    private boolean superchunk$isServerThread() {
        MinecraftServer srv = ((WorldServer) (Object) this).getMinecraftServer();
        return srv == null || srv.isCallingFromMinecraftThread();
    }

    @Unique
    private void superchunk$drainOffThreadTicks() {
        if (this.superchunk$drainingOffThreadTicks || this.superchunk$offThreadTickQueue.isEmpty()) {
            return;
        }
        this.superchunk$drainingOffThreadTicks = true;
        try {
            SuperChunkPendingTickOp op;
            while ((op = this.superchunk$offThreadTickQueue.poll()) != null) {
                if (op.isUpdateBlockTick) {
                    this.updateBlockTick(op.pos, op.block, op.delay, op.priority);
                } else {
                    this.scheduleBlockUpdate(op.pos, op.block, op.delay, op.priority);
                }
            }
        } finally {
            this.superchunk$drainingOffThreadTicks = false;
        }
    }

    @Inject(method = "updateBlockTick", at = @At("HEAD"), cancellable = true)
    private void superchunk$guardUpdateBlockTick(BlockPos pos, Block blockIn, int delay, int priority, CallbackInfo ci) {
        if (!this.superchunk$isServerThread()) {
            if (pos != null && blockIn != null) {
                this.superchunk$offThreadTickQueue.offer(
                        new SuperChunkPendingTickOp(pos.toImmutable(), blockIn, delay, priority, true));
            }
            ci.cancel();
        }
    }

    @Inject(method = "scheduleBlockUpdate", at = @At("HEAD"), cancellable = true)
    private void superchunk$guardScheduleBlockUpdate(BlockPos pos, Block blockIn, int delay, int priority, CallbackInfo ci) {
        if (!this.superchunk$isServerThread()) {
            if (pos != null && blockIn != null) {
                this.superchunk$offThreadTickQueue.offer(
                        new SuperChunkPendingTickOp(pos.toImmutable(), blockIn, delay, priority, false));
            }
            ci.cancel();
        }
    }

    @Inject(method = "isBlockTickPending", at = @At("HEAD"), cancellable = true)
    private void superchunk$guardIsBlockTickPending(BlockPos pos, Block blockType, CallbackInfoReturnable<Boolean> cir) {
        if (!this.superchunk$isServerThread()) {
            cir.setReturnValue(Boolean.FALSE);
        }
    }

    @Inject(method = "isUpdateScheduled", at = @At("HEAD"), cancellable = true)
    private void superchunk$guardIsUpdateScheduled(BlockPos pos, Block blockIn, CallbackInfoReturnable<Boolean> cir) {
        if (!this.superchunk$isServerThread()) {
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        this.superchunk$drainOffThreadTicks();
    }

    @Inject(method = "tickUpdates", at = @At("HEAD"))
    private void superchunk$drainBeforeTickUpdates(boolean runAllPending, CallbackInfoReturnable<Boolean> cir) {
        if (this.superchunk$isServerThread()) {
            this.superchunk$drainOffThreadTicks();
        }
    }

    @Inject(method = "getPendingBlockUpdates(Lnet/minecraft/world/gen/structure/StructureBoundingBox;Z)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true)
    private void superchunk$guardGetPendingBlockUpdates(StructureBoundingBox structureBB, boolean remove,
                                                       CallbackInfoReturnable<List<NextTickListEntry>> cir) {
        if (!this.superchunk$isServerThread()) {
            cir.setReturnValue(Collections.<NextTickListEntry>emptyList());
            return;
        }
        this.superchunk$drainOffThreadTicks();
    }

    @Unique
    private static final class SuperChunkPendingTickOp {
        final BlockPos pos;
        final Block block;
        final int delay;
        final int priority;
        final boolean isUpdateBlockTick;

        SuperChunkPendingTickOp(BlockPos pos, Block block, int delay, int priority, boolean isUpdateBlockTick) {
            this.pos = pos;
            this.block = block;
            this.delay = delay;
            this.priority = priority;
            this.isUpdateBlockTick = isUpdateBlockTick;
        }
    }
}
