// DETACHED (q-0246 adaptation): 1.12.2 に ExplosionDamageCalculator が存在せず、getSeenPercent も無い (露出は doExplosionA 内で World#getBlockDensity としてインライン計算)ため切り離し
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.world.explosions.cache_exposure;

public abstract class ExplosionDamageCalculatorMixin {
}
