// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.blockentity;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

// 1.12.2 readaptation: upstream is a record implementing TickingBlockEntity,
// re-evaluated by LevelChunk's tick list. 1.12.2 has no TickingBlockEntity /
// BlockEntityTickInvoker; World#updateEntities calls ITickable#update()
// directly on the TileEntity. This class becomes the deferred-delegate
// holder (Runnable) stored in the sleeping pending-ticker slot; its tick()
// re-evaluation (sleepUntilTickExclusive vs game time) is preserved in run().
public class SleepUntilTimeBlockEntityTickInvoker implements Runnable {

    private final TileEntity sleepingBlockEntity;
    private final long sleepUntilTickExclusive;
    private final Runnable delegate;

    public SleepUntilTimeBlockEntityTickInvoker(TileEntity sleepingBlockEntity, long sleepUntilTickExclusive,
                                                Runnable delegate) {
        this.sleepingBlockEntity = sleepingBlockEntity;
        this.sleepUntilTickExclusive = sleepUntilTickExclusive;
        this.delegate = delegate;
    }

    // Upstream: TickingBlockEntity#tick()
    @Override
    public void run() {
        World world = this.sleepingBlockEntity.getWorld();
        if (world == null) {
            return;
        }
        long tickTime = world.getTotalWorldTime();
        if (tickTime >= this.sleepUntilTickExclusive) {
            ((SleepingBlockEntity) this.sleepingBlockEntity).setTicker(this.delegate);
            this.delegate.run();
        }
    }

    // Upstream: isRemoved()
    public boolean isRemoved() {
        return this.sleepingBlockEntity.isInvalid();
    }

    // Upstream: getPos()
    public BlockPos getPos() {
        return this.sleepingBlockEntity.getPos();
    }

    // Upstream: getType() via BlockEntityType.getKey(type)
    public String getType() {
        return TileEntity.getKey(this.sleepingBlockEntity.getClass()).toString();
    }
}
