package dev.superchunk.lithium.upstream.common.world;

import net.minecraft.entity.Entity;

public interface ChunkAwareEntityIterable<T extends Entity> {
    Iterable<T> lithium$IterateEntitiesInTrackedSections();
}
