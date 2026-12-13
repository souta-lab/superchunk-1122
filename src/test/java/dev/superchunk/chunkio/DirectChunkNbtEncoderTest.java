package dev.superchunk.chunkio;

import net.minecraft.nbt.CompressedStreamTools;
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
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Bit-exactness gate for q-superchunk-port-0250: for every compound the
 * encoder must emit exactly the bytes vanilla
 * {@code CompressedStreamTools.write} emits, because those bytes are what
 * lands in the region file.
 */
class DirectChunkNbtEncoderTest {

    private static byte[] vanillaBytes(NBTTagCompound compound) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(compound, new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    private static byte[] directBytes(NBTTagCompound compound) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DirectChunkNbtEncoder.write(compound, new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    private static void assertBitExact(NBTTagCompound compound) throws IOException {
        assertArrayEquals(vanillaBytes(compound), directBytes(compound));
    }

    @Test
    void emptyCompoundIsBitExact() throws IOException {
        assertBitExact(new NBTTagCompound());
    }

    @Test
    void everyTagTypeIsBitExact() throws IOException {
        NBTTagCompound compound = new NBTTagCompound();
        compound.setTag("byte", new NBTTagByte((byte) -5));
        compound.setTag("short", new NBTTagShort((short) 12345));
        compound.setTag("int", new NBTTagInt(-987654));
        compound.setTag("long", new NBTTagLong(1234567890123456789L));
        compound.setTag("float", new NBTTagFloat(3.25f));
        compound.setTag("double", new NBTTagDouble(-2.5d));
        compound.setTag("byteArray", new NBTTagByteArray(new byte[]{0, 1, -1, 127, -128}));
        compound.setTag("string", new NBTTagString("SuperChunk ✓ 1.12.2"));
        compound.setTag("intArray", new NBTTagIntArray(new int[]{0, -1, Integer.MAX_VALUE, Integer.MIN_VALUE}));
        compound.setTag("longArray", new NBTTagLongArray(new long[]{0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE}));

        NBTTagList strings = new NBTTagList();
        strings.appendTag(new NBTTagString("a"));
        strings.appendTag(new NBTTagString(""));
        compound.setTag("stringList", strings);
        compound.setTag("emptyList", new NBTTagList());

        NBTTagCompound nested = new NBTTagCompound();
        nested.setTag("inner", new NBTTagInt(42));
        compound.setTag("nested", nested);
        compound.setTag("emptyCompound", new NBTTagCompound());

        assertBitExact(compound);
    }

    /** A tree shaped like a real saved chunk "Level" compound. */
    @Test
    void chunkLevelShapedTreeIsBitExactAndRoundTrips() throws IOException {
        NBTTagCompound level = new NBTTagCompound();
        level.setInteger("xPos", -3);
        level.setInteger("zPos", 17);
        level.setBoolean("TerrainPopulated", true);
        level.setLong("LastUpdate", 123456789L);
        level.setIntArray("HeightMap", new int[256]);
        level.setByteArray("Biomes", new byte[256]);

        NBTTagList sections = new NBTTagList();
        for (int y = 0; y < 3; y++) {
            NBTTagCompound section = new NBTTagCompound();
            section.setByte("Y", (byte) y);
            section.setByteArray("Blocks", new byte[4096]);
            section.setByteArray("Data", new byte[2048]);
            section.setByteArray("BlockLight", new byte[2048]);
            section.setByteArray("SkyLight", new byte[2048]);
            sections.appendTag(section);
        }
        level.setTag("Sections", sections);
        level.setTag("Entities", new NBTTagList());
        level.setTag("TileEntities", new NBTTagList());

        NBTTagCompound root = new NBTTagCompound();
        root.setTag("Level", level);
        root.setInteger("DataVersion", 1343);

        assertBitExact(root);

        // And vanilla must read our bytes back into an equal tree.
        // 1.12.2 CompressedStreamTools.read takes a DataInputStream (no InputStream overload).
        NBTTagCompound readBack = CompressedStreamTools.read(new java.io.DataInputStream(new ByteArrayInputStream(directBytes(root))));
        assertEquals(root, readBack);
    }
}
