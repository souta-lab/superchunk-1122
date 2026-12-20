package dev.superchunk.scheduler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Deterministic colour-wave scheduling for parallel populate
 * (q-superchunk-port-0447, Phase 1A).
 *
 * <p>Vanilla populate of one chunk writes outside its own borders, so two
 * chunks whose write sets overlap must never populate concurrently — and
 * for bit-exact output they must also run in a fixed relative order.
 * Colouring the chunk grid with a periodic pattern gives both properties:
 * chunks of one colour have pairwise-disjoint write sets (they may run in
 * parallel), and processing the colours as sequential waves in ascending
 * colour order makes the interleaving of overlapping writes deterministic
 * regardless of submission order or thread count.
 *
 * <p>Two modes, matched to the populate write shape:
 * <ul>
 *   <li>{@link Mode#NINE} — period 3, 9 colours. Same-colour chunks are at
 *       least 3 apart on each axis, so the legacy write neighbourhood
 *       (the chunk plus a 1-chunk margin on every side, i.e. the full
 *       3x3 area vanilla decoration can touch) is disjoint within a wave.
 *       This is the safe mode for unmodified vanilla populate calls.</li>
 *   <li>{@link Mode#FOUR} — period 2, 4 colours. Same-colour chunks are at
 *       least 2 apart on each axis. That is sufficient only under the
 *       single-anchor discipline, where a chunk's populate writes are
 *       confined to the 2x2 block anchored at the chunk itself
 *       (offsets (0..1, 0..1)): two same-colour anchor blocks
 *       [x, x+1] and [x+2, x+3] never overlap. FOUR must not be used with
 *       populate implementations that write in the -x/-z direction.</li>
 * </ul>
 *
 * <p>Keys are {@code ChunkPos.asLong} values: x in the low 32 bits, z in
 * the high 32 bits (sign-extended on decode). Within one wave, keys are
 * processed in ascending key order, so the schedule depends only on the
 * key set and the mode — never on the order tasks were offered in.
 *
 * <p>This class is Minecraft-free and purely functional; the execution
 * side lives in {@link PopulatePool#runWaveOrdered}.
 */
public final class ColorWaveScheduler {

    public enum Mode {
        NINE(3),
        FOUR(2);

        private final int period;

        Mode(int period) {
            this.period = period;
        }

        public int period() {
            return period;
        }

        public int colorCount() {
            return period * period;
        }
    }

    private ColorWaveScheduler() {
    }

    /** Colour of chunk {@code (x, z)}: {@code floorMod(x,p) + p * floorMod(z,p)}. */
    public static int colorOf(int x, int z, Mode mode) {
        int p = mode.period();
        return Math.floorMod(x, p) + p * Math.floorMod(z, p);
    }

    /** Colour of a {@code ChunkPos.asLong} key. */
    public static int colorOfKey(long key, Mode mode) {
        int x = (int) key;
        int z = (int) (key >> 32);
        return colorOf(x, z, mode);
    }

    /**
     * The single-anchor write block of chunk {@code (x, z)}: the 2x2 chunk
     * area {@code [x, x+1] x [z, z+1]} that an anchor-confined populate may
     * write into (see {@link PopulateAnchor}). Returned as keys in
     * ascending order. Two chunks of the same {@link Mode#FOUR} colour
     * have disjoint anchor blocks — the property that unlocks FOUR once
     * populate runs under anchor confinement.
     */
    public static List<Long> anchorBlockKeys(int x, int z) {
        List<Long> keys = new ArrayList<>(4);
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                keys.add(((long) (z + dz) << 32) | ((x + dx) & 0xffffffffL));
            }
        }
        keys.sort(Comparator.naturalOrder());
        return keys;
    }

    /**
     * True when chunk {@code (wx, wz)} lies inside the single-anchor
     * write block of chunk {@code (x, z)} (offsets (0..1, 0..1) only —
     * writes in the -x/-z direction are never confined).
     */
    public static boolean withinAnchor(int x, int z, int wx, int wz) {
        return wx >= x && wx <= x + 1 && wz >= z && wz <= z + 1;
    }

    /**
     * Groups {@code keys} into waves: a map from colour (ascending) to the
     * keys of that colour sorted ascending. Empty colours are omitted.
     */
    public static Map<Integer, List<Long>> waves(Iterable<Long> keys, Mode mode) {
        Map<Integer, List<Long>> byColor = new TreeMap<>();
        for (Long key : keys) {
            byColor.computeIfAbsent(colorOfKey(key, mode), c -> new ArrayList<>()).add(key);
        }
        for (List<Long> wave : byColor.values()) {
            wave.sort(Comparator.naturalOrder());
        }
        return byColor;
    }
}
