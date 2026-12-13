// DETACHED (q-0246 adaptation): 1.21 の Biome#getTemperature の温度キャッシュ + getHeightAdjustedTemperature は 1.12.2 に無く (getTemperature は final でキャッシュ自体が存在しない)ため切り離し
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.world.temperature_cache;

public abstract class BiomeMixin {
}
