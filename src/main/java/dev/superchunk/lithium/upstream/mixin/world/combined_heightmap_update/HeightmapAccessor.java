// DETACHED (q-0246 adaptation): 1.21 の Heightmap 内部表現 (Types/setHeight/isOpaque) は置換不能概念で、1.12.2 に Heightmap クラスが無い (Chunk.heightMap int[256] のみ)ため切り離し
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.world.combined_heightmap_update;

public interface HeightmapAccessor {
}
