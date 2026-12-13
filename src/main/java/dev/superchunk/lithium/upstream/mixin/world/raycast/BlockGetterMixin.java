// DETACHED (q-0246 adaptation): 1.12.2 に BlockGetter インターフェース・ClipContext・VoxelShape.clip が存在せず、レイキャストは World#rayTraceBlocks(Vec3d,Vec3d,...) で VoxelShape 型保持の設計は置換不能概念のため切り離し
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.world.raycast;

public interface BlockGetterMixin {
}
