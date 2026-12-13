/**
 * This package includes a patch that reduces the memory usage of random position selection when ticking chunks by
 * replacing the repeated BlockPos allocations with a single BlockPos.Mutable that is defensively copied only when
 * passed to unknown code.
 */

package dev.superchunk.lithium.upstream.mixin.alloc.chunk_random;

