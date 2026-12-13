package dev.superchunk.notickvd.common;

/**
 * Implemented on the 1.12.2 chunk holder ({@code PlayerChunkMap$PlayerChunkMapEntry},
 * the counterpart of upstream {@code ChunkHolder}) by
 * {@code notickvd.mixin.MixinChunkHolder}.
 */
public interface IPendingBroadcast {

    /** Whether the holder has unsent chunk/block changes a broadcast pass should flush. */
    boolean superchunk$hasPendingBroadcast();
}
