// DETACHED (q-0246 adaptation): 1.12.2 の BlockRedstoneWire に calculateTargetStrength が存在せず、対応する getMaxCurrentStrength / calculateCurrentChanges の構造が異なる (IBlockState#isRedstoneConductor 相当も IBlockProperties に無い)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.block.redstone_wire;

public class RedStoneWireBlockMixin {
}
