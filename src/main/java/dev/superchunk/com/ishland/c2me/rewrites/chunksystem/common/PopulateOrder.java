package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import java.util.Comparator;

/**
 * The fixed populate start order (q-superchunk-port-0567): the
 * determinisation rule for the cascade source set, shared verbatim by
 * the scheduler wiring, the {@link ChunkSystem} start gate and the
 * verification leg's PREREG.
 *
 * <p>Background: a chunk's final content is written by four populates —
 * its own and those of its west, north and north-west neighbours (a
 * populate of chunk C decorates the 2&times;2 block C, C+(1,0),
 * C+(0,1), C+(1,1)). Call that writer set
 * S(x,z) = {(x,z), (x&minus;1,z), (x,z&minus;1), (x&minus;1,z&minus;1)}.
 * Vanilla runs every populate on the server thread in one sequence, so
 * the arrival order of those four writers at a shared chunk is fixed.
 * The parallel port used to let the region lock's acquisition race
 * decide it instead, so the set of neighbour writes that landed before
 * a chunk's own populate started varied run to run — the (nb) seat of
 * the census divergence (unit K phase separation: 87.4% of pre-start
 * divergence, 139/159, sat on the neighbour-write side).
 *
 * <p>The rule: chunk positions are totally ordered by <b>z ascending,
 * then x ascending</b> (signed comparison). Within S, populate bodies
 * must <em>start</em> in that order: {@link #predecessors(int, int)}
 * lists the members of S that precede a chunk, and the start gate in
 * {@code ChunkSystem.runPopulate} waits for each demanded predecessor
 * to begin before the chunk's own body may begin. Bodies of S members
 * already serialise on the 3&times;3 region lock (their stripe sets
 * overlap), so ordering the starts orders the bodies; completion stays
 * parallel for chunks whose regions are disjoint (&ge;3 apart), which
 * is where the parallelism actually lives.
 *
 * <p>Keys are packed exactly like
 * {@code net.minecraft.util.math.ChunkPos.asLong} (x in the low 32
 * bits, z in the high 32 bits); this class re-implements the packing
 * so the rule is unit-testable without the Minecraft classes. Note the
 * packed key's natural {@code long} order is <em>not</em> this order
 * (x compares unsigned within one z), which is why the comparator is
 * explicit everywhere it is used.
 */
public final class PopulateOrder {

    private PopulateOrder() {
    }

    /** Packs a chunk position exactly like {@code ChunkPos.asLong}. */
    public static long pack(int x, int z) {
        return (long) x & 0xFFFFFFFFL | ((long) z & 0xFFFFFFFFL) << 32;
    }

    public static int unpackX(long key) {
        return (int) key;
    }

    public static int unpackZ(long key) {
        return (int) (key >> 32);
    }

    /** The order itself: z ascending first, then x ascending (both signed). */
    public static int compare(int ax, int az, int bx, int bz) {
        int byZ = Integer.compare(az, bz);
        return byZ != 0 ? byZ : Integer.compare(ax, bx);
    }

    /** {@link #compare} over packed keys. */
    public static int compareKeys(long a, long b) {
        return compare(unpackX(a), unpackZ(a), unpackX(b), unpackZ(b));
    }

    /** The order as a comparator over packed chunk keys. */
    public static final Comparator<Long> KEY_ORDER = PopulateOrder::compareKeys;

    /**
     * The members of the cascade source set S(x,z) that strictly
     * precede (x,z) in the fixed order, as packed keys, in order:
     * (x&minus;1,z&minus;1), (x,z&minus;1), (x+1,z&minus;1),
     * (x&minus;1,z). The north-east entry (x+1,z&minus;1) is not a
     * cascade source of (x,z) itself; it orders the north writer
     * (x,z&minus;1) against the west writer (x&minus;1,z) — both write
     * into (x,z), and (x,z&minus;1) is exactly the north-east
     * predecessor of (x&minus;1,z) — so with this entry every pair of
     * populates whose 2x2 write sets intersect is order-constrained
     * (q-superchunk-port-0603, seat-2 audit qp-sc0602-0639 route 4).
     * A populate of
     * (x,z) may only begin after every one of these that carries
     * outstanding POPULATED demand has begun its own body.
     */
    public static long[] predecessors(int x, int z) {
        return new long[]{
                pack(x - 1, z - 1),
                pack(x, z - 1),
                pack(x + 1, z - 1),
                pack(x - 1, z),
        };
    }
}
