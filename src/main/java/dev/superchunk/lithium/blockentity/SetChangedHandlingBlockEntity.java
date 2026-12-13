// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.lithium.blockentity;

/**
 * Upstream: hook called at the RETURN of BlockEntity#setChanged().
 * 1.12.2 equivalent is TileEntity#markDirty(); see
 * dev.superchunk.mixin.lithium.blockentityticking.sleeping.BlockEntityMixin which dispatches here from markDirty RETURN.
 */
public interface SetChangedHandlingBlockEntity {
    default void lithium$handleSetChanged() {
    }
}
