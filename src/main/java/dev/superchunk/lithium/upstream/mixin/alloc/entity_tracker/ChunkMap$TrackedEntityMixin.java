// DETACHED (q-0246 adaptation): 1.12.2 に ChunkMap$TrackedEntity が存在しない (相当は PlayerChunkMapEntry で、identity hash set を確保しない)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.alloc.entity_tracker;

public abstract class ChunkMap$TrackedEntityMixin {
}
