// DETACHED (q-0246 adaptation): 1.12.2 に LevelReader/LevelAccessor インターフェース・ChunkStatus.FULL・getChunkForCollisions が無く、World#getChunk(BlockPos)/getChunk(int,int) は既に直接実装されているため忠実な注入点が無いことによる切り離し
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.world.chunk_access;

public abstract class LevelMixin {
}
