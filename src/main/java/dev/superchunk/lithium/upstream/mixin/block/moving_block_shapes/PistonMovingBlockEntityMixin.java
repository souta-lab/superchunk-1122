// DETACHED (q-0246 adaptation): VoxelShape を型として保持する設計であり、1.12.2 に VoxelShape / PistonMovingBlockEntity#getCollisionShape が存在しない (TileEntityPiston#getAABB は AxisAlignedBB を返す)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.block.moving_block_shapes;

public abstract class PistonMovingBlockEntityMixin {
}
