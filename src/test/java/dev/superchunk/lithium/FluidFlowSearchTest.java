package dev.superchunk.lithium;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Equivalence gate for the 1.12.2 adaptation of Lithium block.fluid.flow:
 * {@link FluidFlowSearch}'s BFS must return exactly the direction mask of a
 * direct transcription of vanilla {@code BlockDynamicLiquid}
 * ({@code getPossibleFlowDirections} + {@code getSlopeDistance}) over the
 * same cell predicates, for arbitrary passable/hole layouts.
 */
class FluidFlowSearchTest {

    private static final int[] DX = {0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0};

    /** Grid-backed predicates; cells outside the grid are impassable and not holes. */
    private static final class Grid implements FluidFlowSearch.CellAccess {
        private final boolean[][] passable;
        private final boolean[][] hole;
        private final int half;

        Grid(boolean[][] passable, boolean[][] hole) {
            this.passable = passable;
            this.hole = hole;
            this.half = passable.length / 2;
        }

        @Override
        public boolean passable(int dx, int dz) {
            int x = dx + half;
            int z = dz + half;
            return x >= 0 && z >= 0 && x < passable.length && z < passable.length && passable[x][z];
        }

        @Override
        public boolean hole(int dx, int dz) {
            int x = dx + half;
            int z = dz + half;
            return x >= 0 && z >= 0 && x < hole.length && z < hole.length && hole[x][z];
        }
    }

    /** Direct transcription of vanilla getPossibleFlowDirections over CellAccess. */
    private static int vanillaMask(FluidFlowSearch.CellAccess access, int slopeFind) {
        int best = 1000;
        int mask = 0;
        for (int d = 0; d < 4; d++) {
            int dx = DX[d];
            int dz = DZ[d];
            if (!access.passable(dx, dz)) {
                continue;
            }
            int j = access.hole(dx, dz) ? 0 : vanillaSlopeDistance(access, dx, dz, 1, d ^ 1, slopeFind);
            if (j < best) {
                mask = 1 << d;
                best = j;
            } else if (j == best) {
                mask |= 1 << d;
            }
        }
        return mask;
    }

    /** Direct transcription of vanilla getSlopeDistance over CellAccess. */
    private static int vanillaSlopeDistance(FluidFlowSearch.CellAccess access, int x, int z,
                                            int distance, int back, int slopeFind) {
        int best = 1000;
        for (int e = 0; e < 4; e++) {
            if (e == back) {
                continue;
            }
            int nx = x + DX[e];
            int nz = z + DZ[e];
            if (access.passable(nx, nz)) {
                if (access.hole(nx, nz)) {
                    return distance;
                }
                if (distance < slopeFind) {
                    int j = vanillaSlopeDistance(access, nx, nz, distance + 1, e ^ 1, slopeFind);
                    if (j < best) {
                        best = j;
                    }
                }
            }
        }
        return best;
    }

    private static void assertEquivalent(Grid grid, int slopeFind) {
        int expected = vanillaMask(grid, slopeFind);
        int actual = FluidFlowSearch.computeFlowDirectionMask(grid, slopeFind);
        assertEquals(expected, actual,
                () -> "slopeFind=" + slopeFind + " expected mask " + expected + " but got " + actual);
    }

    @Test
    void openFieldWithNoHolesFlowsEverywhere() {
        int n = 15;
        boolean[][] passable = new boolean[n][n];
        boolean[][] hole = new boolean[n][n];
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                passable[x][z] = true;
            }
        }
        Grid grid = new Grid(passable, hole);
        assertEquals(0b1111, FluidFlowSearch.computeFlowDirectionMask(grid, 4));
        assertEquivalent(grid, 4);
        assertEquivalent(grid, 2);
    }

    @Test
    void fullyBlockedFlowsNowhere() {
        Grid grid = new Grid(new boolean[15][15], new boolean[15][15]);
        assertEquals(0, FluidFlowSearch.computeFlowDirectionMask(grid, 4));
        assertEquivalent(grid, 4);
    }

    @Test
    void adjacentHoleWinsAlone() {
        int n = 15;
        boolean[][] passable = new boolean[n][n];
        boolean[][] hole = new boolean[n][n];
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                passable[x][z] = true;
            }
        }
        hole[n / 2][n / 2 - 1] = true; // north neighbour is a hole
        Grid grid = new Grid(passable, hole);
        assertEquals(0b0001, FluidFlowSearch.computeFlowDirectionMask(grid, 4));
        assertEquivalent(grid, 4);
    }

    @Test
    void sourceCellItselfCanBeTheHole() {
        // Regression: the source cell is a legal hole target for vanilla's
        // per-direction DFS, but only examined from another neighbour cell
        // (the direct step back is banned), so its value is >= 3 and it is
        // undetectable at slopeFindDistance 2. With the source as the only
        // hole and slopeFindDistance 4, every direction scores exactly 3.
        int n = 15;
        boolean[][] passable = new boolean[n][n];
        boolean[][] hole = new boolean[n][n];
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                passable[x][z] = true;
            }
        }
        hole[n / 2][n / 2] = true; // the source cell itself
        Grid grid = new Grid(passable, hole);
        assertEquals(0b1111, FluidFlowSearch.computeFlowDirectionMask(grid, 4));
        assertEquivalent(grid, 2);
        assertEquivalent(grid, 4);
    }

    @Test
    void sourceHoleLosesToCloserHole() {
        // Holes at the source (value 3 at best, undetectable at
        // slopeFindDistance 2) and at (2, 1) (value 2 for SOUTH and EAST):
        // SOUTH and EAST win at both slope distances.
        int n = 15;
        boolean[][] passable = new boolean[n][n];
        boolean[][] hole = new boolean[n][n];
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                passable[x][z] = true;
            }
        }
        hole[n / 2][n / 2] = true;         // the source cell itself
        hole[n / 2 + 2][n / 2 + 1] = true; // (2, 1)
        Grid grid = new Grid(passable, hole);
        assertEquals(0b1010, FluidFlowSearch.computeFlowDirectionMask(grid, 2));
        assertEquals(0b1010, FluidFlowSearch.computeFlowDirectionMask(grid, 4));
        assertEquivalent(grid, 2);
        assertEquivalent(grid, 4);
    }

    @Test
    void randomLayoutsMatchVanilla() {
        Random random = new Random(0x5EED_1213L);
        int n = 17;
        for (int trial = 0; trial < 400; trial++) {
            boolean[][] passable = new boolean[n][n];
            boolean[][] hole = new boolean[n][n];
            double passDensity = 0.35 + 0.6 * random.nextDouble();
            double holeDensity = 0.05 + 0.35 * random.nextDouble();
            for (int x = 0; x < n; x++) {
                for (int z = 0; z < n; z++) {
                    passable[x][z] = random.nextDouble() < passDensity;
                    hole[x][z] = random.nextDouble() < holeDensity;
                }
            }
            Grid grid = new Grid(passable, hole);
            assertEquivalent(grid, 2);
            assertEquivalent(grid, 4);
        }
    }

    @Test
    void corridorLayoutsMatchVanilla() {
        // Sparse passable cells force long winding shortest paths where
        // same-level mask union and the reversal rule matter most.
        Random random = new Random(0xC022_1D02L);
        int n = 17;
        for (int trial = 0; trial < 400; trial++) {
            boolean[][] passable = new boolean[n][n];
            boolean[][] hole = new boolean[n][n];
            for (int x = 0; x < n; x++) {
                for (int z = 0; z < n; z++) {
                    passable[x][z] = random.nextDouble() < 0.45;
                    hole[x][z] = passable[x][z] && random.nextDouble() < 0.12;
                }
            }
            Grid grid = new Grid(passable, hole);
            assertEquivalent(grid, 2);
            assertEquivalent(grid, 4);
        }
    }
}
