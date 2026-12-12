package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.PlainBufferedOutputStream;
import net.minecraft.world.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.BufferedOutputStream;
import java.io.OutputStream;

/**
 * Applies {@link PlainBufferedOutputStream} on the RegionFile write path
 * (q-superchunk-port-0220, residual R3 of q-superchunk-port-0217).
 *
 * <p>Vanilla 1.12.2 {@code RegionFile.getChunkDataOutputStream} builds
 * {@code new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(new ChunkBuffer(x, z))))}
 * (verified against the patched Minecraft sources in the RFG cache). The
 * {@code BufferedOutputStream} layer buffers the deflated bytes into the
 * in-memory {@code ChunkBuffer}; it is written by exactly one thread (the
 * chunk-save drain, itself striped per region file by
 * {@code AnvilChunkLoaderMixin}), so its synchronization is pure overhead.
 * This redirect substitutes the unsynchronized drop-in with identical
 * buffer size and flush/chunking boundaries, so the bytes handed to
 * {@code ChunkBuffer} — and therefore the region file on disk — are
 * unchanged.
 *
 * <p>Gated by the same {@code chunkio.asyncChunkIo} toggle as the async
 * drain; with the toggle off the vanilla {@code BufferedOutputStream} is
 * constructed exactly as before. The mixin belongs to the chunkio group,
 * so the plugin's UniversalTweaks / CubicChunks stand-downs cover it.
 *
 * <p>Read side ({@code AsyncAnvilIo.submit} for decompression): judged
 * <em>not</em> to wire in the same item — see {@code AsyncAnvilIo}'s
 * class documentation for the reasoning.
 */
@Mixin(RegionFile.class)
public abstract class RegionFileMixin {

    @Redirect(method = {"getChunkDataOutputStream(II)Ljava/io/DataOutputStream;",
            "func_76710_b(II)Ljava/io/DataOutputStream;"},
            at = @At(value = "NEW", target = "java/io/BufferedOutputStream"),
            remap = false, require = 1, allow = 1)
    private BufferedOutputStream superchunk$plainBuffered(OutputStream out) {
        return SuperChunkMod.config().asyncChunkIo()
                ? new PlainBufferedOutputStream(out)
                : new BufferedOutputStream(out);
    }
}
