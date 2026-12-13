/**
 * This package includes a patch that stores the hashcode to avoid recalculating it.
 */
@MixinConfigOption(description = "BlockNeighborGroups used in fluid code cache their hashcode")
package dev.superchunk.lithium.upstream.mixin.cached_hashcode;

import dev.superchunk.net.caffeinemc.gradle.MixinConfigOption;