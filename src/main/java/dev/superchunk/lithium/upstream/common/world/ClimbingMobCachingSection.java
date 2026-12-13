package dev.superchunk.lithium.upstream.common.world;

import dev.superchunk.lithium.upstream.common.entity.pushable.BlockCachingEntity;
import dev.superchunk.lithium.upstream.common.entity.pushable.EntityPushablePredicate;
import dev.superchunk.lithium.upstream.common.util.AbortableIterationConsumer;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import java.util.ArrayList;

public interface ClimbingMobCachingSection {

    AbortableIterationConsumer.Continuation lithium$collectPushableEntities(World world, Entity except, AxisAlignedBB box, EntityPushablePredicate<? super Entity> entityPushablePredicate, ArrayList<Entity> entities);

    void lithium$onEntityModifiedCachedBlock(BlockCachingEntity entity, IBlockState newBlockState);
}
