package dev.superchunk.scheduler;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/common/idle_tasks/IThreadedAnvilChunkStorage.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Upstream declares {@code boolean c2me$runOneChunkAutoSave()} on
 * {@code IThreadedAnvilChunkStorage} (implemented by the ChunkMap mixin);
 * renamed to the 1.12.2-side {@code superchunk$} prefix convention and moved
 * here because the 1.12.2 target ({@code AnvilChunkLoader}) is reached through
 * {@code ChunkProviderServer.chunkLoader}, not through a ServerLevel chunk
 * source. This helper file is the one addition beyond the five named
 * deliverables: without an interface, {@code EnhancedAutosaveServerMixin}
 * cannot invoke the loader mixin's method through the target instance.
 */
public interface ChunkLoaderIdleAutosave {

    /** @return true if one pending chunk save was advanced by this call. */
    boolean superchunk$runOneChunkAutoSave();

}
