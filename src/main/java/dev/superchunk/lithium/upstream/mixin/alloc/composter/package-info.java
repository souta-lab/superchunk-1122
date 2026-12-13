/**
 * This package includes a patch that reduces the memory usage and performance impact of Composter usages. The repeated
 * array allocations are replaced by the came copy that is stored in a static final field.
 */

package dev.superchunk.lithium.upstream.mixin.alloc.composter;

