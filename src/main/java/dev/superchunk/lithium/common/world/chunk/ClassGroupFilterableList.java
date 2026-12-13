package dev.superchunk.lithium.common.world.chunk;

import dev.superchunk.lithium.common.entity.EntityClassGroup;

import java.util.Collection;

public interface ClassGroupFilterableList<T> {
    Collection<T> lithium$getAllOfGroupType(EntityClassGroup type);

}