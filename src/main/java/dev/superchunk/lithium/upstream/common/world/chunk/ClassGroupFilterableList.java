package dev.superchunk.lithium.upstream.common.world.chunk;

import dev.superchunk.lithium.upstream.common.entity.EntityClassGroup;

import java.util.Collection;

public interface ClassGroupFilterableList<T> {
    Collection<T> lithium$getAllOfGroupType(EntityClassGroup type);

}