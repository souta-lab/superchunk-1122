package dev.superchunk.notickvd.common;

/**
 * Implemented on {@code PlayerChunkMap} (the 1.21 {@code DistanceManager}
 * counterpart) by {@code notickvd.mixin.MixinPlayerChunkMapNoTick}.
 */
public interface ChunkTicketManagerExtension {

    long c2me$getPendingLoadsCount();

    int c2me$getManagedChunksCount();

    void c2me$closeNoTickVD();

    /**
     * The per-world {@link NoTickSystem}, for companion feeders sharing the
     * scheduler-thread machinery that runs {@link PlayerNoTickLoader}
     * (upstream: SuperChunk predictiveGen; that consumer is not ported here,
     * see the TODO(1122) notes in {@link NoTickSystem}).
     */
    NoTickSystem superchunk$getNoTickSystem();
}
