/**
 * This package includes patches that reduce the memory usage and performance impact of Enum usages. The defensive copy
 * in Enum values() function is avoided by reusing the came copy that is stored in a static final field.
 */

package dev.superchunk.lithium.upstream.mixin.alloc.enum_values;

