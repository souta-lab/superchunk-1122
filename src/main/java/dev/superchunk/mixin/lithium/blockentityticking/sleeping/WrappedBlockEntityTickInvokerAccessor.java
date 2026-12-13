// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

// NO 1.12.2 EQUIVALENT: LevelChunk$RebindableTickingBlockEntityWrapper does
// not exist in 1.12.2 (no TickingBlockEntity at all; World#updateEntities
// calls ITickable#update() directly). This accessor is therefore NOT a
// mixin in 1.12.2; it is kept as a plain slot interface so that
// SleepingBlockEntity's upstream shape (get/set wrapped ticker) transcribes
// faithfully. Implementations in 1.12.2 leave it null (see SleepingBlockEntity).
// Upstream original:
//   @Mixin(targets = "net/minecraft/world/level/chunk/LevelChunk$RebindableTickingBlockEntityWrapper")
//   @Invoker("rebind") void callSetWrapped(TickingBlockEntity wrapped);
//   @Accessor("ticker") TickingBlockEntity getWrapped();
public interface WrappedBlockEntityTickInvokerAccessor {
    void callSetWrapped(Runnable wrapped);

    Runnable getWrapped();
}
