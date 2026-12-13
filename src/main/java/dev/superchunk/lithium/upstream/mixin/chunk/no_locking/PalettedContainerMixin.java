// DETACHED (q-0246 adaptation): Built on 1.21 PalettedContainer / ThreadingDetector acquire-release locking internals, which do not exist in 1.12.2 (chunk blocks are ExtendedBlockStorage/BlockStateContainer with no ThreadingDetector); PalettedContainer internal representation is irreplaceable per adaptation rules
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.chunk.no_locking;

public abstract class PalettedContainerMixin {
}
