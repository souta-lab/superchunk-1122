package dev.superchunk.mixin.server;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.scheduler.ChunkLoaderIdleAutosave;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Map;

/**
 * Transcribed from upstream C2ME (bundled in SuperChunk) com/ishland/c2me/opts/scheduling/mixin/idle_tasks/autosave/enhanced_autosave/MixinThreadedAnvilChunkStorage.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.
 *
 * <p>Upstream target is {@code ChunkMap} (modern ThreadedAnvilChunkStorage's
 * holder map): it keeps a resumable iterator over {@code visibleChunkMap} and
 * {@code saveChunkIfNeeded(chunkHolder)} snapshots one dirty chunk per call,
 * searching at most 128 holders per call. 1.12.2 has no ChunkHolder map on
 * the loader side — loaded chunks live in
 * {@code ChunkProviderServer.loadedChunks} and the loader only owns the
 * pending-save queue ({@code chunksToSave}) plus the disk-write pump
 * ({@code writeNextIO()}).
 *
 * <p>1.12.2 adaptation preserving the idle-time spreading intent: one call
 * advances the disk-write side by one vanilla {@code writeNextIO()} step
 * (one pending NBT snapshot to its region file). The snapshot side
 * ({@code AnvilChunkLoader.saveChunk} called from the chunk-provider tick
 * path when a chunk is dirty) stays on the vanilla path, so autosave work is
 * spread over idle gaps exactly like upstream, just at the write stage
 * instead of the snapshot stage. Dropped vs upstream, with reasons:
 * <ul>
 *   <li>{@code updatingChunkMap} / {@code visibleChunkMap} / resumable
 *       X-entry iterator: no 1.12.2 counterpart on {@code AnvilChunkLoader};
 *       {@code writeNextIO()} already picks one pending entry per call.</li>
 *   <li>{@code onTick} iterator-refresh inject at {@code ChunkMap.tick}
 *       RETURN: {@code AnvilChunkLoader} has no tick method in 1.12.2.</li>
 *   <li>{@code mainThreadExecutor.isSameThread()} guard:
 *       {@code AnvilChunkLoader} holds no executor/thread reference in
 *       1.12.2. The caller ({@code EnhancedAutosaveServerMixin}) already
 *       restricts calls to the server thread.</li>
 *   <li>{@code level.noSave()} guard: the loader has no level reference in
 *       1.12.2; the server-side caller only reaches loaders of live worlds.</li>
 * </ul>
 *
 * <p>Conflict with the chunkio mixin, resolved in q-superchunk-port-0252:
 * the existing {@code dev.superchunk.mixin.chunkio.AnvilChunkLoaderMixin}
 * cancellable-injects {@code writeNextIO} HEAD and drains the whole pending
 * queue per call (blocking until the drain is on disk) when
 * {@code chunkio.async} is on. Calling {@code writeNextIO()} from idle time
 * would therefore drain everything synchronously on the server thread
 * instead of advancing one chunk. Resolution: while async chunk IO is
 * enabled the async drain already empties the pending queue at every
 * vanilla {@code writeNextIO()} call, so there is nothing left for idle
 * spreading to spread; {@link #superchunk$runOneChunkAutoSave()} stands
 * down (returns {@code false}) in that configuration. With async chunk IO
 * off, vanilla {@code writeNextIO()} keeps its one-chunk-per-call
 * semantics and the idle step behaves as intended. Also note the plugin
 * stand-down asymmetry: this mixin sits in the {@code server.} package per
 * the brief, so the UniversalTweaks stand-down (which covers only
 * {@code chunkio.}) does not cover it, while the CubicChunks stand-down
 * (covers {@code server.}) does.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class EnhancedAutosaveChunkLoaderMixin implements ChunkLoaderIdleAutosave {

    // Upstream Config.autoSaveMode == ENHANCED is the upstream default;
    // SuperChunkConfig has no autosave key yet (constant true, config not
    // modified — see EnhancedAutosaveServerMixin).
    // Note: no config toggle on the 1.12.2 side yet (see server mixin).

    // Fields proven by the existing chunkio.AnvilChunkLoaderMixin shadows.
    @Shadow
    private Map<ChunkPos, NBTTagCompound> chunksToSave;

    // Vanilla 1.12.2 pump: writes one pending chunk, returns true iff more
    // pending work remains (proven by chunkio.AnvilChunkLoaderMixin).
    @Shadow
    public abstract boolean writeNextIO();

    @Unique
    @Override
    public boolean superchunk$runOneChunkAutoSave() {
        // writeNextIO conflict gate (q-superchunk-port-0252): with async
        // chunk IO on, the chunkio mixin turns every writeNextIO() call
        // into a full blocking drain, and the pending queue never lingers
        // anyway. Stand down; the one-step path below is vanilla-only.
        if (SuperChunkMod.config().asyncChunkIo()) {
            return false;
        }
        if (this.chunksToSave == null || this.chunksToSave.isEmpty()) {
            return false;
        }
        int before = this.chunksToSave.size();
        this.writeNextIO();
        // One chunk advanced iff the pending queue shrank (vanilla path
        // writes exactly one entry per call; the async path may drain more).
        return this.chunksToSave.size() < before;
    }

}
