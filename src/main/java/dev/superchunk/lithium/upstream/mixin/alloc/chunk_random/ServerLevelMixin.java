// DETACHED (q-0246 adaptation): 1.12.2 に ServerLevel#tickChunk / getBlockRandomPos が存在しない (相当処理は WorldServer#updateBlocks にインライン化されており、ランダムティック位置はその場で確保される)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.alloc.chunk_random;

public abstract class ServerLevelMixin {
}
