// DETACHED (q-0246 adaptation): 1.21 LevelChunkSection.setBlockState(...,boolean lock) / ThreadingDetector locking does not exist in 1.12.2: ExtendedBlockStorage.set(int,int,int,IBlockState) has no lock flag or detector to strip, so no faithful injection point remains
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.chunk.no_locking;

public abstract class LevelChunkSectionMixin {
}
