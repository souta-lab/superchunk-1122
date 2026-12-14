package dev.superchunk.notickvd.common;

/**
 * Implemented on {@code PlayerChunkMap} (the 1.21 {@code DistanceManager}
 * counterpart) by {@code notickvd.mixin.MixinPlayerChunkMapNoTick}.
 */
public interface ChunkTicketManagerExtension {

    long c2me$getPendingLoadsCount();

    int c2me$getManagedChunksCount();

    /**
     * q-superchunk-port-0277 (status separation): true when this chunk is
     * held loaded by the no-tick loader (Accessible) but no player entry
     * watches it, so it must not receive block ticks, entity ticks, or
     * tile-entity ticks. The tick gates in the notickvd mixin module
     * (MixinWorldServerStatusFilter / MixinWorldStatusGates) consult this.
     */
    boolean c2me$isNoTickOnlyChunk(int x, int z);

    void c2me$closeNoTickVD();

    /**
     * The per-world {@link NoTickSystem}, for companion feeders sharing the
     * scheduler-thread machinery that runs {@link PlayerNoTickLoader}
     * (upstream: SuperChunk predictiveGen; that consumer is not ported here,
     * see the Note (1.12.2):notes in {@link NoTickSystem}).
     */
    NoTickSystem superchunk$getNoTickSystem();
}
