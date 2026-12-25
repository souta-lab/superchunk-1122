package dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the populate start order rule (q-superchunk-port-0567): the
 * total order over chunk positions (z ascending, then x ascending)
 * and the predecessor shape of the cascade source set S. The rule is
 * shared by the scheduler wiring, the ChunkSystem start gate and the
 * verification leg's PREREG, so it is pinned here as a pure function
 * of coordinates.
 */
class PopulateOrderTest {

    @Test
    void packMatchesChunkPosAsLongLayout() {
        // ChunkPos.asLong: x in the low 32 bits, z in the high 32 bits,
        // both masked to unsigned width before packing.
        assertEquals(0L, PopulateOrder.pack(0, 0));
        assertEquals(1L, PopulateOrder.pack(1, 0));
        assertEquals(1L << 32, PopulateOrder.pack(0, 1));
        assertEquals(-1L, PopulateOrder.pack(-1, -1));
        assertEquals(0xFFFFFFFFL, PopulateOrder.pack(-1, 0));
        assertEquals(0xFFFFFFFF00000000L, PopulateOrder.pack(0, -1));
        for (int x = -40; x <= 40; x += 7) {
            for (int z = -40; z <= 40; z += 7) {
                long key = PopulateOrder.pack(x, z);
                assertEquals(x, PopulateOrder.unpackX(key));
                assertEquals(z, PopulateOrder.unpackZ(key));
            }
        }
    }

    @Test
    void orderIsZMajorThenX() {
        // z dominates: any chunk on an earlier row precedes any chunk
        // on a later row, whatever the x values.
        assertTrue(PopulateOrder.compare(100, -1, -100, 0) < 0);
        assertTrue(PopulateOrder.compare(-100, 0, 100, -1) > 0);
        // Within one row, x ascending (signed: -1 precedes 0 precedes 1).
        assertTrue(PopulateOrder.compare(-1, 5, 0, 5) < 0);
        assertTrue(PopulateOrder.compare(0, 5, 1, 5) < 0);
        assertTrue(PopulateOrder.compare(1, 5, -1, 5) > 0);
        assertEquals(0, PopulateOrder.compare(3, -7, 3, -7));
    }

    @Test
    void orderIsATotalOrderOverAGrid() {
        List<Long> keys = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                keys.add(PopulateOrder.pack(x, z));
            }
        }
        for (long a : keys) {
            assertEquals(0, PopulateOrder.compareKeys(a, a));
            for (long b : keys) {
                int ab = Integer.signum(PopulateOrder.compareKeys(a, b));
                int ba = Integer.signum(PopulateOrder.compareKeys(b, a));
                assertEquals(-ab, ba, "antisymmetry for " + a + " vs " + b);
                if (a != b) {
                    assertTrue(ab != 0, "distinct positions must not compare equal");
                }
            }
        }
        // Sorted output must be strictly increasing in (z, x) sequence.
        keys.sort(PopulateOrder.KEY_ORDER);
        int prevX = Integer.MIN_VALUE;
        int prevZ = Integer.MIN_VALUE;
        for (long key : keys) {
            int x = PopulateOrder.unpackX(key);
            int z = PopulateOrder.unpackZ(key);
            assertTrue(z > prevZ || (z == prevZ && x > prevX),
                    "sorted sequence must walk rows west-to-east, north row first");
            prevX = x;
            prevZ = z;
        }
    }

    @Test
    void predecessorsAreTheEarlierMembersOfTheCascadeSourceSet() {
        // S(5,7) = {(5,7), (4,7), (5,6), (4,6)}; in (z,x) order the
        // predecessors of (5,7) are (4,6), (5,6), (4,7) — in that order.
        // q-superchunk-port-0603 adds the north-east (6,6): it is not a
        // cascade source of (5,7), it orders (5,7)'s north writer
        // against its west writer through predecessors(4,7).
        long[] preds = PopulateOrder.predecessors(5, 7);
        assertEquals(4, preds.length);
        assertEquals(PopulateOrder.pack(4, 6), preds[0]);
        assertEquals(PopulateOrder.pack(5, 6), preds[1]);
        assertEquals(PopulateOrder.pack(6, 6), preds[2]);
        assertEquals(PopulateOrder.pack(4, 7), preds[3]);
        // Negative coordinates follow the same rule.
        long[] neg = PopulateOrder.predecessors(-3, -2);
        assertEquals(4, neg.length);
        assertEquals(PopulateOrder.pack(-4, -3), neg[0]);
        assertEquals(PopulateOrder.pack(-3, -3), neg[1]);
        assertEquals(PopulateOrder.pack(-2, -3), neg[2]);
        assertEquals(PopulateOrder.pack(-4, -2), neg[3]);
    }

    @Test
    void northWriterIsOrderedBeforeWestWriter() {
        // The seat-2 route-4 pair (qp-sc0602-0639): the north chunk
        // (cx, cz-1) and the west chunk (cx-1, cz) both write into
        // (cx, cz). North precedes west in the fixed order, and the
        // constraint must exist: north is the north-east predecessor
        // of west.
        long north = PopulateOrder.pack(5, 6);
        boolean found = false;
        for (long pred : PopulateOrder.predecessors(4, 7)) {
            if (pred == north) {
                found = true;
            }
        }
        assertTrue(found, "north writer (5,6) must be a predecessor of west writer (4,7)");
    }

    @Test
    void everyIntersectingWritePairIsOrderConstrained() {
        // Write set of (x,z) is {(x,z), (x+1,z), (x,z+1), (x+1,z+1)}.
        // For every pair u < v (fixed order) whose write sets
        // intersect, u must appear in predecessors(v): no populate
        // pair that can write the same chunk is left to a lock race.
        for (int ux = -6; ux <= 6; ux++) {
            for (int uz = -6; uz <= 6; uz++) {
                for (int vx = -6; vx <= 6; vx++) {
                    for (int vz = -6; vz <= 6; vz++) {
                        if (PopulateOrder.compare(ux, uz, vx, vz) >= 0) {
                            continue;
                        }
                        // The 2x2 write blocks [x,x+1]x[z,z+1] overlap
                        // exactly when both deltas are <= 1 (diagonals
                        // included: they share the corner chunk).
                        boolean intersect = Math.abs(ux - vx) <= 1 && Math.abs(uz - vz) <= 1;
                        if (!intersect) {
                            continue;
                        }
                        long u = PopulateOrder.pack(ux, uz);
                        boolean found = false;
                        for (long pred : PopulateOrder.predecessors(vx, vz)) {
                            if (pred == u) {
                                found = true;
                            }
                        }
                        assertTrue(found, "(" + ux + "," + uz + ") must precede (" + vx + "," + vz + ")");
                    }
                }
            }
        }
    }

    @Test
    void wavefrontLevelStrictlyDecreasesOverPredecessors() {
        // L(x,z) = x + 2z strictly decreases over every predecessor,
        // so the gate graph is acyclic and one wavefront (constant L)
        // never blocks itself: wavefront parallelism is preserved.
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                int level = x + 2 * z;
                for (long pred : PopulateOrder.predecessors(x, z)) {
                    int px = PopulateOrder.unpackX(pred);
                    int pz = PopulateOrder.unpackZ(pred);
                    assertTrue(px + 2 * pz < level,
                            "predecessor level must be strictly smaller");
                }
            }
        }
    }

    @Test
    void predecessorsStrictlyPrecedeAndAreThemselvesOrdered() {
        for (int x = -10; x <= 10; x += 3) {
            for (int z = -10; z <= 10; z += 3) {
                long self = PopulateOrder.pack(x, z);
                long prev = Long.MIN_VALUE;
                boolean first = true;
                for (long pred : PopulateOrder.predecessors(x, z)) {
                    assertTrue(PopulateOrder.compareKeys(pred, self) < 0,
                            "predecessor must strictly precede its chunk");
                    if (!first) {
                        assertTrue(PopulateOrder.compareKeys(prev, pred) < 0,
                                "predecessors must be listed in the fixed order");
                    }
                    prev = pred;
                    first = false;
                }
            }
        }
    }

    @Test
    void cascadeSourceRelationIsSymmetric() {
        // (x,z) is a predecessor of exactly the chunks its populate
        // writes into besides itself: (x+1,z), (x,z+1), (x+1,z+1).
        // For each of those, (x,z) must appear in their predecessor
        // lists — the gate's writer-set view and the populate's
        // write-set view must agree.
        int[][] written = {{1, 0}, {0, 1}, {1, 1}};
        for (int x = -8; x <= 8; x += 4) {
            for (int z = -8; z <= 8; z += 4) {
                long self = PopulateOrder.pack(x, z);
                for (int[] d : written) {
                    boolean found = false;
                    for (long pred : PopulateOrder.predecessors(x + d[0], z + d[1])) {
                        if (pred == self) {
                            found = true;
                        }
                    }
                    assertTrue(found, "(" + x + "," + z + ") must gate the populate of ("
                            + (x + d[0]) + "," + (z + d[1]) + ")");
                }
                // And it must not gate any other neighbour's populate.
                int[][] notWritten = {{-1, 0}, {0, -1}, {-1, -1}, {2, 0}, {0, 2}, {1, -1}};
                for (int[] d : notWritten) {
                    for (long pred : PopulateOrder.predecessors(x + d[0], z + d[1])) {
                        assertTrue(pred != self, "(" + x + "," + z + ") must not gate ("
                                + (x + d[0]) + "," + (z + d[1]) + ")");
                    }
                }
            }
        }
    }
}
