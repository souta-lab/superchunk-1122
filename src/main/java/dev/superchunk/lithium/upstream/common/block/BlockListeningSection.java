package dev.superchunk.lithium.upstream.common.block;

import dev.superchunk.lithium.upstream.common.tracking.block.SectionedBlockChangeTracker;
import net.minecraft.world.World;

public interface BlockListeningSection {

    void lithium$addToCallback(ListeningBlockStatePredicate blockGroup, SectionedBlockChangeTracker tracker, long sectionPos, World world);

    void lithium$removeFromCallback(ListeningBlockStatePredicate blockGroup, SectionedBlockChangeTracker tracker);

}
