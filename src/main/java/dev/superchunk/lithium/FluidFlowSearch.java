package dev.superchunk.lithium;

/**
 * Lithium {@code block.fluid.flow} (upstream {@code FlowingFluidMixin}),
 * re-derived for the 1.12.2 flow search it optimises.
 *
 * <p>Vanilla 1.12.2 {@code BlockDynamicLiquid.getPossibleFlowDirections}
 * runs, for each of the four horizontal neighbours, a recursive DFS
 * ({@code getSlopeDistance}) that re-reads block states on every visit and
 * revisits cells exponentially often along different paths. Upstream
 * Lithium replaces the modern equivalent with a breadth-first search over
 * a cached diamond of block states; this class is the same meaning
 * expressed against the 1.12.2 predicates:
 *
 * <ul>
 *   <li>{@code passable(dx, dz)} mirrors vanilla's per-cell test
 *       {@code !isBlocked(cell) && (material(cell) != liquid || level > 0)}
 *       (the adapter supplies it, including the {@code isBlocked} check).</li>
 *   <li>{@code hole(dx, dz)} mirrors {@code !isBlocked(cell.down)}.</li>
 *   <li>The result is the set of starting directions whose nearest hole
 *       distance is minimal; when no hole is reachable within
 *       {@code slopeFindDistance} steps of a neighbour, every passable
 *       starting direction is returned (vanilla's all-1000 fallback).</li>
 * </ul>
 *
 * <p>Equivalence with the vanilla DFS, per starting direction: the DFS
 * returns the distance of the nearest hole, because a hole found at the
 * current depth short-circuits the call with that depth and deeper
 * results can never be smaller. Its only pruning rule is "never step
 * back into the cell you came from", which cannot remove a shortest
 * path (shortest paths are simple, hence reversal-free), so the value
 * equals the plain shortest-path distance to a hole in the grid graph
 * where hole cells are terminal (the DFS returns on examining a hole
 * and never expands it) and the single edge from the starting neighbour
 * back into the source cell is removed (the DFS bans exactly that first
 * step; entering the source cell later, via another neighbour, is legal
 * and is modelled by treating it as an ordinary cell everywhere except
 * in the root's own expansion). A breadth-first search per direction
 * over exactly that graph therefore returns the same value, and the
 * min/tie combination over the four directions is vanilla's own.
 *
 * <p>Cells are addressed with upstream Lithium's diamond indexing:
 * {@code row = (dx + dz + R) / 2}, {@code col = dx - dz + R} over a grid
 * of {@code (R + 1) * (2R + 1)} slots. The forward map is injective over
 * the diamond {@code |dx| + |dz| <= R} (two cells sharing a row and
 * column would need opposite parities of {@code dx + dz} against the
 * same {@code dx - dz}, which no pair of cells has), but it has no exact
 * inverse under truncating division, so the search carries cell
 * coordinates explicitly and never decodes an index.
 */
public final class FluidFlowSearch {

    /** Offsets in {@code EnumFacing.Plane.HORIZONTAL} order: NORTH, SOUTH, WEST, EAST. */
    private static final int[] DX = {0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0};

    /** Per-cell predicates of the flow search, in offsets from the source cell. */
    public interface CellAccess {
        /** Vanilla: the fluid may spread into this cell (not blocked; foreign material or level &gt; 0). */
        boolean passable(int dx, int dz);

        /** Vanilla: the cell below is not blocked, so fluid falls here (distance 0 target). */
        boolean hole(int dx, int dz);
    }

    private FluidFlowSearch() {
    }

    /** Number of slots in the diamond grid for the given radius. */
    public static int cellCount(int radius) {
        return (radius + 1) * (2 * radius + 1);
    }

    /** Diamond index of an offset; only meaningful for {@code |dx| + |dz| <= radius}. */
    public static int index(int dx, int dz, int radius) {
        int row = (dx + dz + radius) / 2;
        int col = dx - dz + radius;
        return row * (2 * radius + 1) + col;
    }

    /**
     * Computes the flow-direction bitmask (bit i = HORIZONTAL direction i)
     * exactly as vanilla {@code getPossibleFlowDirections} would.
     */
    public static int computeFlowDirectionMask(CellAccess access, int slopeFindDistance) {
        int best = 1000;
        int mask = 0;
        for (int d = 0; d < 4; d++) {
            if (!access.passable(DX[d], DZ[d])) {
                continue;
            }
            int j = access.hole(DX[d], DZ[d])
                    ? 0
                    : slopeDistance(access, d, slopeFindDistance);
            if (j < best) {
                mask = 1 << d;
                best = j;
            } else if (j == best) {
                mask |= 1 << d;
            }
        }
        return mask;
    }

    /**
     * Breadth-first counterpart of vanilla {@code getSlopeDistance},
     * rooted at the starting neighbour of direction {@code dir}: returns
     * the distance of the nearest hole, or 1000 when no hole lies within
     * {@code slopeFindDistance} steps.
     */
    private static int slopeDistance(CellAccess access, int dir, int slopeFindDistance) {
        // Cells examined from the root lie within slopeFindDistance steps
        // of it, hence within slopeFindDistance + 1 of the source cell.
        int radius = slopeFindDistance + 1;
        int size = cellCount(radius);
        boolean[] visited = new boolean[size];
        boolean[] impassable = new boolean[size];
        int[] frontierX = new int[size];
        int[] frontierZ = new int[size];
        int frontierSize = 0;
        int rootX = DX[dir];
        int rootZ = DZ[dir];
        visited[index(rootX, rootZ, radius)] = true;
        frontierX[frontierSize] = rootX;
        frontierZ[frontierSize] = rootZ;
        frontierSize++;

        // The frontier holds cells at distance dist - 1 from the root;
        // their children are at distance dist, mirroring the vanilla call
        // getSlopeDistance(neighbour, 1, ...) whose children are examined
        // with distance 1 and which recurses only while
        // distance < slopeFindDistance.
        for (int dist = 1; dist <= slopeFindDistance && frontierSize > 0; dist++) {
            int[] nextX = new int[size];
            int[] nextZ = new int[size];
            int nextSize = 0;
            for (int f = 0; f < frontierSize; f++) {
                int x = frontierX[f];
                int z = frontierZ[f];
                boolean isRoot = dist == 1;
                for (int e = 0; e < 4; e++) {
                    int nx = x + DX[e];
                    int nz = z + DZ[e];
                    if (isRoot && nx == 0 && nz == 0) {
                        // Vanilla bans exactly this first step back into
                        // the source cell. Entering it later (from another
                        // neighbour cell) is legal and handled normally.
                        continue;
                    }
                    if (Math.abs(nx) + Math.abs(nz) > radius) {
                        continue;
                    }
                    int nidx = index(nx, nz, radius);
                    if (visited[nidx] || impassable[nidx]) {
                        continue;
                    }
                    if (!access.passable(nx, nz)) {
                        impassable[nidx] = true;
                        continue;
                    }
                    visited[nidx] = true;
                    if (access.hole(nx, nz)) {
                        return dist;
                    }
                    nextX[nextSize] = nx;
                    nextZ[nextSize] = nz;
                    nextSize++;
                }
            }
            frontierX = nextX;
            frontierZ = nextZ;
            frontierSize = nextSize;
        }
        return 1000;
    }
}
