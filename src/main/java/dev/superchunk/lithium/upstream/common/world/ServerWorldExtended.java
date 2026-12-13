package dev.superchunk.lithium.upstream.common.world;

import net.minecraft.entity.EntityLiving;

public interface ServerWorldExtended {
    void lithium$setNavigationActive(EntityLiving mobEntity);

    void lithium$setNavigationInactive(EntityLiving mobEntity);
}
