// q-superchunk-port-0263 (1.12.2 adaptation): net.minecraft.core.BlockBox does not exist in
// 1.12.2. Minimal local replacement carrying the inclusive min/max corners BlockSearch uses.
package dev.superchunk.lithium.upstream.common.world.block_pattern_matching;

import net.minecraft.util.math.BlockPos;

public final class BlockBox {
    private final BlockPos min;
    private final BlockPos max;

    public BlockBox(BlockPos min, BlockPos max) {
        this.min = min;
        this.max = max;
    }

    public BlockPos min() {
        return this.min;
    }

    public BlockPos max() {
        return this.max;
    }
}
