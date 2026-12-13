package dev.superchunk.chunkio;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;

import java.io.DataOutput;
import java.io.IOException;

/**
 * DirectChunkNbtEncoder (q-superchunk-port-0250): the 1.12.2 form of upstream
 * SuperChunk's DirectEncode / FastPalette idea for the chunk-save path — a
 * direct, allocation-light encoder from an {@link NBTTagCompound} tree to the
 * exact NBT binary form that vanilla
 * {@code CompressedStreamTools.write(NBTTagCompound, DataOutput)} produces.
 *
 * <p>Vanilla's path walks the tree through {@code NBTBase.write(DataOutput)}
 * with a fresh {@code DataOutputStream} wrapper per chunk and per-tag virtual
 * dispatch into package-private writers. This encoder writes the same wire
 * format straight onto the caller's {@link DataOutput}: tag id, modified-UTF
 * name (via {@code writeUTF}, the same routine vanilla uses, so the bytes are
 * identical by construction), then the payload, recursing inline. Compound
 * entries are emitted in {@code getKeySet()} iteration order — the same order
 * vanilla's {@code NBTTagCompound.write} uses over the same map instance — so
 * for any given compound the output is bit-exact against vanilla, which the
 * unit test pins for every tag type including nested compounds, lists and the
 * primitive arrays a chunk "Level" tree is made of.
 *
 * <p>No per-chunk stream wrappers, no intermediate byte arrays and no string
 * building: the only allocations are the ones the caller's stream itself
 * makes. The class is stateless and therefore safe to call from the parallel
 * {@code AsyncAnvilIo} stripes as well as the vanilla file-IO thread.
 *
 * <p>Stand-down: wired into {@code AnvilChunkLoader.writeChunkData} only, as
 * part of the chunkio mixin group (the plugin's UniversalTweaks / CubicChunks
 * stand-downs apply), and gated by {@code chunkio.directEncode} (default
 * true); with the toggle off the vanilla {@code CompressedStreamTools.write}
 * call runs untouched and the saved bytes are vanilla's own.
 */
public final class DirectChunkNbtEncoder {

    private static final java.lang.reflect.Field LONG_ARRAY_DATA = resolveLongArrayData();

    private static java.lang.reflect.Field resolveLongArrayData() {
        for (String name : new String[] {"data", "field_193587_b"}) {
            try {
                java.lang.reflect.Field field = NBTTagLongArray.class.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // try the next name
            }
        }
        throw new IllegalStateException("NBTTagLongArray data field not found");
    }

    private static long[] longArrayData(NBTTagLongArray tag) throws IOException {
        try {
            return (long[]) LONG_ARRAY_DATA.get(tag);
        } catch (IllegalAccessException e) {
            throw new IOException("Cannot read NBTTagLongArray data", e);
        }
    }

    private DirectChunkNbtEncoder() {
    }

    /**
     * Writes {@code compound} to {@code out} in exactly the bytes
     * {@code CompressedStreamTools.write(compound, out)} would produce:
     * root tag id (10), the empty root name, then the compound payload.
     */
    public static void write(NBTTagCompound compound, DataOutput out) throws IOException {
        out.writeByte(compound.getId());
        out.writeUTF("");
        writeCompoundPayload(compound, out);
    }

    private static void writeCompoundPayload(NBTTagCompound compound, DataOutput out) throws IOException {
        for (String name : compound.getKeySet()) {
            NBTBase tag = compound.getTag(name);
            out.writeByte(tag.getId());
            out.writeUTF(name);
            writePayload(tag, out);
        }
        out.writeByte(0); // TAG_End
    }

    private static void writeListPayload(NBTTagList list, DataOutput out) throws IOException {
        out.writeByte(list.getTagType());
        int count = list.tagCount();
        out.writeInt(count);
        for (int i = 0; i < count; i++) {
            writePayload(list.get(i), out);
        }
    }

    private static void writePayload(NBTBase tag, DataOutput out) throws IOException {
        switch (tag.getId()) {
            case 1 -> out.writeByte(((NBTTagByte) tag).getByte());
            case 2 -> out.writeShort(((NBTTagShort) tag).getShort());
            case 3 -> out.writeInt(((NBTTagInt) tag).getInt());
            case 4 -> out.writeLong(((NBTTagLong) tag).getLong());
            case 5 -> out.writeFloat(((NBTTagFloat) tag).getFloat());
            case 6 -> out.writeDouble(((NBTTagDouble) tag).getDouble());
            case 7 -> {
                byte[] data = ((NBTTagByteArray) tag).getByteArray();
                out.writeInt(data.length);
                out.write(data);
            }
            case 8 -> out.writeUTF(((NBTTagString) tag).getString());
            case 9 -> writeListPayload((NBTTagList) tag, out);
            case 10 -> writeCompoundPayload((NBTTagCompound) tag, out);
            case 11 -> {
                int[] data = ((NBTTagIntArray) tag).getIntArray();
                out.writeInt(data.length);
                for (int value : data) {
                    out.writeInt(value);
                }
            }
            case 12 -> {
                // 1.12.2 NBTTagLongArray has no getLongArray() accessor
                // (added in later versions); read the private data field
                // directly. FML's ReflectionHelper name lookup does not
                // resolve in the unit-test runtime, so plain reflection is
                // used with both the MCP and SRG names.
                long[] data = longArrayData((NBTTagLongArray) tag);
                out.writeInt(data.length);
                for (long value : data) {
                    out.writeLong(value);
                }
            }
            default -> throw new IOException("Unknown NBT tag id " + tag.getId()
                    + " (" + tag.getClass().getName() + "); refusing to emit non-vanilla bytes");
        }
    }
}
