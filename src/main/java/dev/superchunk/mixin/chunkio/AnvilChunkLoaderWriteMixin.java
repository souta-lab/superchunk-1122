package dev.superchunk.mixin.chunkio;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.chunkio.DirectChunkNbtEncoder;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.DataOutput;
import java.io.IOException;

/**
 * DirectChunkNbtEncoder wiring (q-superchunk-port-0250): redirects the single
 * {@code CompressedStreamTools.write} call inside
 * {@code AnvilChunkLoader.writeChunkData} — the tail of every chunk save,
 * reached both from the vanilla file-IO thread and from SuperChunk's
 * {@code AsyncAnvilIo} stripes — to {@link DirectChunkNbtEncoder}, which
 * emits byte-for-byte the same NBT stream without the per-chunk stream
 * wrapper and per-tag writer dispatch.
 *
 * <p>Bit-exactness is the contract: the saved region bytes are unchanged
 * (the redirect sits before RegionFile's zlib framing, which is untouched),
 * and {@code DirectChunkNbtEncoderTest} pins equality against
 * {@code CompressedStreamTools.write} for every tag type.
 *
 * <p>Gated by {@code chunkio.directEncode} (default true); with the toggle
 * off the vanilla call runs untouched. Part of the chunkio group, so the
 * plugin's UniversalTweaks / CubicChunks stand-downs apply.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderWriteMixin {

    @Redirect(method = "writeChunkData",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/nbt/CompressedStreamTools;write(Lnet/minecraft/nbt/NBTTagCompound;Ljava/io/DataOutput;)V"),
            require = 1)
    private void superchunk$directEncodeChunk(NBTTagCompound compound, DataOutput out) throws IOException {
        if (!SuperChunkMod.config().directChunkEncode()) {
            CompressedStreamTools.write(compound, out);
            return;
        }
        DirectChunkNbtEncoder.write(compound, out);
    }
}
