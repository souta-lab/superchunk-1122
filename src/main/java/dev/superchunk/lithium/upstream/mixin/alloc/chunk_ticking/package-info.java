/**
 * This package includes a patch that reduces the memory usage of Chunk ticking. Instead of creating a new ArrayList for
 * every tick, the previous list is cleared and reused.
 */

package dev.superchunk.lithium.upstream.mixin.alloc.chunk_ticking;

