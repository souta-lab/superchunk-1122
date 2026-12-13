// DETACHED (q-0246 adaptation): 1.12.2 に ServerChunkCache / tickChunks() / tick(BooleanSupplier,boolean) が存在しない (相当は ChunkProviderServer#tick() だが Lists.newArrayList によるコピーを行わない)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.alloc.chunk_ticking;

public abstract class ServerChunkCacheMixin {
}
