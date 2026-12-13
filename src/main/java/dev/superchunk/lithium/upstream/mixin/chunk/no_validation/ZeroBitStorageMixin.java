// DETACHED (q-0246 adaptation): 1.21 ZeroBitStorage does not exist in 1.12.2: BlockStateContainer always uses BitArray with >=4 bits (no zero-bit/single-value storage), so there is no target class or Validate call site to redirect
// Original 1.21 code preserved in git commit 101c1eb; not deleted.
package dev.superchunk.lithium.upstream.mixin.chunk.no_validation;

public abstract class ZeroBitStorageMixin {
}
