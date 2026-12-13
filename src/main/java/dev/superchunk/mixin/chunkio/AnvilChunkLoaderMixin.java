package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.AsyncSerializationManager;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;

/**
 * Parallelises the Anvil chunk-save drain (Phase 1B).
 *
 * <p>Vanilla {@code writeNextIO()} writes exactly one pending chunk per call on the
 * single {@code File IO Thread}. The pending {@code NBTTagCompound}s are immutable
 * snapshots by then (built on the server thread in {@code saveChunk}), so the actual
 * write — {@code CompressedStreamTools.write} + zlib into a {@code RegionFile} — is
 * safe to run in parallel <em>across</em> region files.
 *
 * <p>The pipeline itself (claim the pending set, stripe by region
 * file, write in parallel, join) lives in
 * {@link AsyncSerializationManager}; this mixin is only the hook: it
 * gates on {@code chunkio.async}, delegates, and preserves
 * {@code writeNextIO}'s contract — chunks being saved are tracked in
 * {@code chunksBeingSaved} for the whole write, per-chunk failures are
 * logged and swallowed, and the method returns {@code true} iff
 * pending work remains, so {@code flush()} still terminates exactly
 * when every pending chunk is on disk.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderMixin {

    @Shadow
    @Final
    private Map<ChunkPos, NBTTagCompound> chunksToSave;

    @Shadow
    @Final
    private Set<ChunkPos> chunksBeingSaved;

    @Shadow
    @Final
    public File chunkSaveLocation;

    @Shadow
    private void writeChunkData(ChunkPos pos, NBTTagCompound compound) throws IOException {
        throw new AssertionError();
    }

    @Inject(method = "writeNextIO", at = @At("HEAD"), cancellable = true)
    private void superchunk$writeNextIOParallel(CallbackInfoReturnable<Boolean> cir) {
        if (!SuperChunkMod.config().asyncChunkIo() || this.chunksToSave.isEmpty()) {
            return; // vanilla path (also keeps the vanilla "All chunks are saved" flush log)
        }
        boolean workRemains = AsyncSerializationManager.drainPendingSaves(
                this.chunksToSave, this.chunksBeingSaved, this.chunkSaveLocation,
                this::writeChunkData);
        cir.setReturnValue(workRemains);
    }
}
