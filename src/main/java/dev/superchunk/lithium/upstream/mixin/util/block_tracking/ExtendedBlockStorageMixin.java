package dev.superchunk.lithium.upstream.mixin.util.block_tracking;

import dev.superchunk.lithium.upstream.common.block.BlockCountingSection;
import dev.superchunk.lithium.upstream.common.block.BlockListeningSection;
import dev.superchunk.lithium.upstream.common.block.BlockStateFlagHolder;
import dev.superchunk.lithium.upstream.common.block.BlockStateFlags;
import dev.superchunk.lithium.upstream.common.block.ListeningBlockStatePredicate;
import dev.superchunk.lithium.upstream.common.block.TrackedBlockStatePredicate;
import dev.superchunk.lithium.upstream.common.tracking.block.ChunkSectionChangeCallback;
import dev.superchunk.lithium.upstream.common.tracking.block.SectionedBlockChangeTracker;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.12.2 adaptation of upstream {@code LevelChunkSectionMixin} (the q-0246
 * transcription of that mixin stays DETACHED: it is built on 1.21
 * PalettedContainer count callbacks). This is the same counting + listening
 * contract re-expressed against {@link ExtendedBlockStorage}:
 *
 * <ul>
 *   <li>Flag counts are (re)built exactly in {@code recalculateRefCounts()}
 *       (the 1.12.2 analogue of {@code recalcBlockCounts()}), maintained
 *       incrementally from {@code set(...)} afterwards, and lazily
 *       over-estimated on first query for sections that were filled without a
 *       recount (the upstream {@code fastInitClientCounts} shape: a count of
 *       4096 can never incorrectly reach 0, so {@code mayContainAny} has no
 *       false negatives).</li>
 *   <li>The listening side is upstream's, unchanged: trackers register through
 *       {@link ChunkSectionChangeCallback}, and a state change notifies the
 *       callback for every flag in the listening mask whose predicate outcome
 *       is affected.</li>
 * </ul>
 *
 * Bulk fills that bypass {@code set(...)} (NBT load writes the data container
 * directly) happen before the section is published, and the recount hook runs
 * before the chunk becomes accessible, so counts cannot desync through them.
 */
@Mixin(ExtendedBlockStorage.class)
public abstract class ExtendedBlockStorageMixin implements BlockCountingSection, BlockListeningSection {

    @Unique
    private short[] countsByFlag = null;
    @Unique
    private ChunkSectionChangeCallback changeListener;
    @Unique
    private short listeningMask;

    @Unique
    private static void addToFlagCount(short[] countsByFlag, IBlockState state, short change) {
        int flags = ((BlockStateFlagHolder) state).lithium$getAllFlags();
        int i;
        while ((i = Integer.numberOfTrailingZeros(flags)) < 32 && i < countsByFlag.length) {
            countsByFlag[i] += change;
            flags &= ~(1 << i);
        }
    }

    @Override
    public boolean lithium$mayContainAny(TrackedBlockStatePredicate trackedBlockStatePredicate) {
        if (this.countsByFlag == null) {
            fastInitCounts();
        }
        return this.countsByFlag[trackedBlockStatePredicate.getIndex()] != (short) 0;
    }

    @Unique
    private void fastInitCounts() {
        this.countsByFlag = new short[BlockStateFlags.NUM_TRACKED_FLAGS];
        ExtendedBlockStorage self = (ExtendedBlockStorage) (Object) this;
        int seenFlags = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    seenFlags |= ((BlockStateFlagHolder) self.get(x, y, z)).lithium$getAllFlags();
                }
            }
        }
        int i;
        int remaining = seenFlags;
        while ((i = Integer.numberOfTrailingZeros(remaining)) < 32 && i < this.countsByFlag.length) {
            this.countsByFlag[i] = 16 * 16 * 16;
            remaining &= ~(1 << i);
        }
    }

    @Inject(method = "recalculateRefCounts", at = @At("HEAD"))
    private void createFlagCounters(CallbackInfo ci) {
        this.countsByFlag = new short[BlockStateFlags.NUM_TRACKED_FLAGS];
        ExtendedBlockStorage self = (ExtendedBlockStorage) (Object) this;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    addToFlagCount(this.countsByFlag, self.get(x, y, z), (short) 1);
                }
            }
        }
    }

    @Inject(method = "set", at = @At("HEAD"))
    private void updateFlagCounters(int x, int y, int z, IBlockState state, CallbackInfo ci) {
        if (this.countsByFlag == null && this.listeningMask == 0) {
            return;
        }
        // Mirror set()'s own cleaning so flag lookups see the stored state.
        if (state instanceof net.minecraftforge.common.property.IExtendedBlockState) {
            state = ((net.minecraftforge.common.property.IExtendedBlockState) state).getClean();
        }
        IBlockState oldState = ((ExtendedBlockStorage) (Object) this).get(x, y, z);
        if (oldState != state) {
            this.lithium$trackBlockStateChange(state, oldState);
        }
    }

    @Override
    public void lithium$trackBlockStateChange(IBlockState newState, IBlockState oldState) {
        short[] countsByFlag = this.countsByFlag;
        if (countsByFlag == null) {
            // Still notify listeners: the counting side is allowed to be
            // uninitialized (upstream returns here because its sections always
            // had a palette callback installed; in 1.12.2 a section can be
            // listened to before any recount ran).
            if (this.listeningMask != 0) {
                int prevFlags = ((BlockStateFlagHolder) oldState).lithium$getAllFlags();
                int flags = ((BlockStateFlagHolder) newState).lithium$getAllFlags();
                int iterateFlags = BlockStateFlags.LISTENING_MASK_OR & this.listeningMask & (prevFlags | flags);
                int flagIndex;
                while ((flagIndex = Integer.numberOfTrailingZeros(iterateFlags)) < 32) {
                    int flagBit = 1 << flagIndex;
                    if ((this.listeningMask & flagBit) != 0) {
                        this.listeningMask = this.changeListener.onBlockChange(flagIndex, this);
                    }
                    iterateFlags &= ~flagBit;
                }
            }
            return;
        }
        int prevFlags = ((BlockStateFlagHolder) oldState).lithium$getAllFlags();
        int flags = ((BlockStateFlagHolder) newState).lithium$getAllFlags();

        int flagsXOR = prevFlags ^ flags;
        int iterateFlags = (~BlockStateFlags.LISTENING_MASK_OR & flagsXOR) |
                (BlockStateFlags.LISTENING_MASK_OR & this.listeningMask & (prevFlags | flags));
        int flagIndex;

        while ((flagIndex = Integer.numberOfTrailingZeros(iterateFlags)) < 32 && flagIndex < countsByFlag.length) {
            int flagBit = 1 << flagIndex;
            if ((flagsXOR & flagBit) != 0) {
                countsByFlag[flagIndex] += (short) (1 - (((prevFlags >>> flagIndex) & 1) << 1));
            }
            if ((this.listeningMask & flagBit) != 0) {
                this.listeningMask = this.changeListener.onBlockChange(flagIndex, this);
            }
            iterateFlags &= ~flagBit;
        }
    }

    @Override
    public void lithium$addToCallback(ListeningBlockStatePredicate blockGroup, SectionedBlockChangeTracker tracker, long sectionPos, World world) {
        if (this.changeListener == null) {
            if (sectionPos == Long.MIN_VALUE || world == null) {
                throw new IllegalArgumentException("Expected world and section pos during intialization!");
            }
            this.changeListener = ChunkSectionChangeCallback.create(sectionPos, world);
        }

        this.listeningMask = this.changeListener.addTracker(tracker, blockGroup);
    }

    @Override
    public void lithium$removeFromCallback(ListeningBlockStatePredicate blockGroup, SectionedBlockChangeTracker tracker) {
        if (this.changeListener != null) {
            this.listeningMask = this.changeListener.removeTracker(tracker, blockGroup);
        }
    }
}
