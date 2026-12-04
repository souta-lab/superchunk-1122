package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.AsyncAnvilIo;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parallelises the Anvil chunk-save drain (Phase 1B).
 *
 * <p>Vanilla {@code writeNextIO()} writes exactly one pending chunk per call on the
 * single {@code File IO Thread}. The pending {@code NBTTagCompound}s are immutable
 * snapshots by then (built on the server thread in {@code saveChunk}), so the actual
 * write — {@code CompressedStreamTools.write} + zlib into a {@code RegionFile} — is
 * safe to run in parallel <em>across</em> region files. {@link AsyncAnvilIo} stripes
 * by (directory, region x, region z), which keeps writes to the same
 * {@code RegionFile} strictly serial (it is not thread-safe) while different region
 * files proceed concurrently.
 *
 * <p>Semantics preserved from vanilla: chunks being saved are tracked in
 * {@code chunksBeingSaved} for the whole write (so {@code addChunkToPending} keeps
 * dropping duplicates), per-chunk failures are logged and swallowed, and the method
 * returns {@code true} iff pending work remains. {@code flush()} therefore still
 * terminates exactly when every pending chunk is on disk.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderMixin {

    private static final Logger SUPERCHUNK_LOGGER = LogManager.getLogger("SuperChunk-ChunkIO");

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

        // Claim every pending entry up front, mirroring vanilla's being-saved bookkeeping.
        List<Map.Entry<ChunkPos, NBTTagCompound>> batch = new ArrayList<>();
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : this.chunksToSave.entrySet()) {
            if (this.chunksBeingSaved.add(entry.getKey())) {
                batch.add(entry);
            }
        }
        if (batch.isEmpty()) {
            cir.setReturnValue(true); // everything pending is already being saved elsewhere
            return;
        }
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : batch) {
            this.chunksToSave.remove(entry.getKey(), entry.getValue());
        }

        AsyncAnvilIo io = AsyncAnvilIo.get(SuperChunkMod.config().worldgenThreads());
        List<Long> stripes = new ArrayList<>(batch.size());
        for (Map.Entry<ChunkPos, NBTTagCompound> entry : batch) {
            ChunkPos pos = entry.getKey();
            NBTTagCompound compound = entry.getValue();
            long stripe = superchunk$regionStripe(pos);
            stripes.add(stripe);
            io.submitStriped(stripe, () -> {
                try {
                    this.writeChunkData(pos, compound);
                } catch (Exception e) {
                    SUPERCHUNK_LOGGER.error("Failed to save chunk", e);
                } finally {
                    this.chunksBeingSaved.remove(pos);
                }
            });
        }
        // writeNextIO's contract is synchronous: block until this drain is on disk.
        io.awaitStripes(stripes);

        cir.setReturnValue(!this.chunksToSave.isEmpty());
    }

    /** Stripe key: one stripe per region file within this loader's directory. */
    private long superchunk$regionStripe(ChunkPos pos) {
        long regionX = pos.x >> 5;
        long regionZ = pos.z >> 5;
        long dirHash = this.chunkSaveLocation.getAbsolutePath().hashCode() & 0xffffffffL;
        return (dirHash << 32) | ((regionX & 0xffffL) << 16) | (regionZ & 0xffffL);
    }
}
