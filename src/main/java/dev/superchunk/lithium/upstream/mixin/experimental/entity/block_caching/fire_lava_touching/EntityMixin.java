// DETACHED (q-0246 adaptation): 1.12.2 に Entity#move(MoverType,Vec3) / World#getBlockStatesIfLoaded / Stream#noneMatch の経路が存在しない (火炎判定は onUpdate 内の isFlammableWithin)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.experimental.entity.block_caching.fire_lava_touching;

public abstract class EntityMixin {
}
