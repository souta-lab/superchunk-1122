package dev.superchunk.chunkio;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

/**
 * The counting behind the 1.12.2 form of upstream's {@code MixinPalettedContainerCount},
 * apart from the mixin so it can be tested (q-superchunk-port-0271).
 *
 * <p>1122-ADAPT: upstream's version unpacks each {@code long} independently
 * ({@code 64 / bits} whole entries per word), which matches 1.21's
 * {@code SimpleBitStorage}: entries never span a word boundary there. The 1.12.2
 * {@code BitArray} is a continuous bit stream instead — {@code BitArray.setAt} /
 * {@code getAt} explicitly handle an entry split across two longs — so this
 * implementation reads the stream sequentially and entries may span words.
 * The contract is unchanged: the returned map holds, for every id present, how
 * often it occurs, built with one {@code addTo} per distinct id in the order
 * the ids first appear — the same insertion sequence vanilla's per-entry
 * {@code addTo(id, 1)} produces, so a map built this way has the same table
 * state and iteration order as vanilla's.
 */
public final class PaletteCounting {

    /** Widest storage counted by array: 1,024 ids. The registry palette is wider and goes to vanilla. */
    public static final int MAX_BITS = 10;

    private PaletteCounting() {
    }

    /**
     * How often each id occurs in the packed storage behind a 1.12.2
     * {@code BitArray} ({@code raw} is {@code BitArray.getBackingLongArray()}),
     * in the map a per-entry {@code addTo(id, 1)} walk builds.
     *
     * @param raw  the backing longs of the storage
     * @param bits bits per entry (1..{@link #MAX_BITS})
     * @param size number of entries in the storage
     */
    public static Int2IntOpenHashMap count(long[] raw, int bits, int size) {
        final int[] counts = new int[1 << bits];
        final int[] order = new int[1 << bits];
        final long mask = (1L << bits) - 1L;
        int distinct = 0;
        int wordIndex = 0;
        int offset = 0;
        long word = raw.length == 0 ? 0L : raw[0];
        for (int i = 0; i < size; i++) {
            final int id;
            if (offset + bits <= 64) {
                id = (int) ((word >>> offset) & mask);
                offset += bits;
                if (offset == 64) {
                    offset = 0;
                    wordIndex++;
                    word = wordIndex < raw.length ? raw[wordIndex] : 0L;
                }
            } else {
                // Entry spans into the next long (the 1.12.2 BitArray layout;
                // impossible in 1.21's SimpleBitStorage).
                final long next = wordIndex + 1 < raw.length ? raw[wordIndex + 1] : 0L;
                id = (int) (((word >>> offset) | (next << (64 - offset))) & mask);
                wordIndex++;
                word = next;
                offset = offset + bits - 64;
            }
            if (counts[id]++ == 0) {
                order[distinct++] = id;
            }
        }
        final Int2IntOpenHashMap map = new Int2IntOpenHashMap();
        for (int i = 0; i < distinct; i++) {
            map.addTo(order[i], counts[order[i]]);
        }
        return map;
    }
}
