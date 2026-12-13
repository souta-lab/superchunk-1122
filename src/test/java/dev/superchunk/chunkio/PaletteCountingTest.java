package dev.superchunk.chunkio;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.util.BitArray;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * q-superchunk-port-0271: {@link PaletteCounting} against the real 1.12.2
 * {@link BitArray}. The reference is the naive per-entry walk vanilla makes
 * ({@code getAt} + {@code addTo} in scan order); the fast counter must build
 * the identical map — same counts, same first-appearance insertion order,
 * hence the same iteration order. Bit widths 5, 6 and 7 are the interesting
 * ones: their entries span long boundaries in the 1.12.2 bit stream, which
 * 1.21's {@code SimpleBitStorage} layout (and upstream's per-long unpacking)
 * never produces.
 */
class PaletteCountingTest {

    @Test
    void countsMatchNaiveWalkForEveryBitWidth() {
        for (int bits = 1; bits <= PaletteCounting.MAX_BITS; bits++) {
            BitArray storage = new BitArray(bits, 4096);
            Random random = new Random(0x5EEDL + bits);
            int idSpace = Math.min(1 << bits, 29);
            for (int i = 0; i < 4096; i++) {
                // Skew towards 0 (air) the way real sections look.
                int id = random.nextInt(4) == 0 ? random.nextInt(idSpace) : 0;
                storage.setAt(i, id);
            }
            assertCountingEqualsReference(storage, bits, 4096);
        }
    }

    @Test
    void entriesSpanningLongBoundaries() {
        // bits=5: entry 12 occupies stream bits 60..64 and spans two longs.
        for (int bits : new int[]{5, 6, 7}) {
            BitArray storage = new BitArray(bits, 4096);
            int maxId = (1 << bits) - 1;
            for (int i = 0; i < 4096; i++) {
                storage.setAt(i, (i * 7 + 3) & maxId);
            }
            assertCountingEqualsReference(storage, bits, 4096);
        }
    }

    @Test
    void allZeroStorageIsOneEntry() {
        BitArray storage = new BitArray(4, 4096);
        Int2IntOpenHashMap map = PaletteCounting.count(storage.getBackingLongArray(), 4, 4096);
        assertEquals(1, map.size());
        assertEquals(4096, map.get(0));
    }

    @Test
    void partialLastLong() {
        // A storage whose size is not a whole number of longs.
        BitArray storage = new BitArray(5, 100);
        Random random = new Random(42L);
        for (int i = 0; i < 100; i++) {
            storage.setAt(i, random.nextInt(32));
        }
        assertCountingEqualsReference(storage, 5, 100);
    }

    private static void assertCountingEqualsReference(BitArray storage, int bits, int size) {
        Int2IntOpenHashMap reference = new Int2IntOpenHashMap();
        for (int i = 0; i < size; i++) {
            reference.addTo(storage.getAt(i), 1);
        }
        Int2IntOpenHashMap actual = PaletteCounting.count(storage.getBackingLongArray(), bits, size);
        assertEquals(reference, actual, "counts differ at bits=" + bits);
        List<Integer> referenceOrder = keyOrder(reference);
        List<Integer> actualOrder = keyOrder(actual);
        assertEquals(referenceOrder, actualOrder, "iteration order differs at bits=" + bits);
    }

    private static List<Integer> keyOrder(Int2IntOpenHashMap map) {
        List<Integer> keys = new ArrayList<>();
        for (Int2IntMap.Entry entry : map.int2IntEntrySet()) {
            keys.add(entry.getIntKey());
        }
        return keys;
    }
}
