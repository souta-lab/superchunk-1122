package dev.superchunk.lithium.upstream.mixin.util.block_tracking;

import dev.superchunk.lithium.upstream.common.block.BlockStateFlagHolder;
import dev.superchunk.lithium.upstream.common.block.BlockStateFlags;
import dev.superchunk.lithium.upstream.common.block.TrackedBlockStatePredicate;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = BlockBehaviour.BlockStateBase.class, priority = 1010)
public class BlockStateBaseMixin implements BlockStateFlagHolder {
    @Unique
    private int flags;

    @Override
    public void lithium$initializeFlags() {
        TrackedBlockStatePredicate.FULLY_INITIALIZED.set(true);

        int flags = 0;

        for (int i = 0; i < BlockStateFlags.FLAGS.length; i++) {
            //noinspection ConstantConditions
            if (BlockStateFlags.FLAGS[i].test((BlockState) (Object) this)) {
                flags |= 1 << i;
            }
        }

        this.flags = flags;
    }

    @Override
    public int lithium$getAllFlags() {
        return this.flags;
    }
}
