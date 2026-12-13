package dev.superchunk.lithium.upstream.common.entity;

import net.minecraft.pathfinding.PathNavigate;

public interface NavigatingEntity {
    boolean lithium$isRegisteredToWorld();

    void lithium$setRegisteredToWorld(PathNavigate navigation);

    PathNavigate lithium$getRegisteredNavigation();

    void lithium$updateNavigationRegistration();

}
