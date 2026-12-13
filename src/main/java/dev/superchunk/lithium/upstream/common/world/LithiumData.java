package dev.superchunk.lithium.upstream.common.world;

import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import dev.superchunk.lithium.upstream.common.tracking.block.ChunkSectionChangeCallback;
import dev.superchunk.lithium.upstream.common.tracking.block.SectionedBlockChangeTracker;
import dev.superchunk.lithium.upstream.common.tracking.entity.SectionedEntityMovementTracker;
import dev.superchunk.lithium.upstream.common.util.deduplication.LithiumInterner;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.item.ItemStack;

import java.util.Objects;

public interface LithiumData {

    record Data(
            GameEventDispatcherStorage gameEventDispatchers,

            // Cached ominous banner, must not be mutated.
            ItemStack ominousBanner,

            // Set of active mob navigations (active = have a path)
            ReferenceOpenHashSet<PathNavigate> activeNavigations,

            // Block change tracker deduplication
            LithiumInterner<SectionedBlockChangeTracker> blockChangeTrackers,

            // Entity movement tracker deduplication
            LithiumInterner<SectionedEntityMovementTracker<?, ?>> entityMovementTrackers,

            // Block ChunkSection listeners
            Long2ReferenceOpenHashMap<ChunkSectionChangeCallback> chunkSectionChangeCallbacks
    ) {
        // 1.12.2 adaptation (q-0263): the ominous banner cache needs the 1.21 registry /
        // banner-pattern system, which does not exist in 1.12.2; the banner stays null
        // (consumers must already handle a null banner) and Data is constructed without a
        // registry argument, matching the data_storage LevelMixin call site.
        public Data() {
            this(
                    new GameEventDispatcherStorage(),
                    null,
                    new ReferenceOpenHashSet<>(),
                    new LithiumInterner<>(),
                    new LithiumInterner<>(),
                    new Long2ReferenceOpenHashMap<>()
            );
        }
    }

    LithiumData.Data lithium$getData();
}
