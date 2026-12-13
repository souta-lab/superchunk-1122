package dev.superchunk.lighting;

/**
 * SuperChunk's native 1.12.2 lighting engine (q-superchunk-port-0219,
 * ScalableLux-port hybrid seat).
 *
 * <p>This is an original implementation of the same propagation rules
 * vanilla {@code World.checkLightFor} / {@code World.getRawLight} use, so
 * the stable light field it converges to is vanilla's. The differences are
 * structural only:
 * <ul>
 *   <li>one growable primitive queue (packed {@code long} positions plus a
 *   parallel level array) instead of vanilla's fixed-size
 *   {@code lightUpdateBlockList} int array and per-entry {@code BlockPos}
 *   allocations. Vanilla silently drops queue entries when its array fills
 *   ({@code k2 < length - 6} guard); this engine completes them, so where
 *   vanilla's queue would have truncated an update the engine reaches the
 *   fixpoint vanilla intended instead of leaving stale light.</li>
 *   <li>opacity / emission reads go through {@link LightVolume}, whose
 *   vanilla adapter can serve them from the per-state flag cache
 *   (q-superchunk-port-0218) instead of re-invoking block hooks.</li>
 *   <li>updates are only ever queued for positions that can store light
 *   ({@link LightVolume#canStore}). At world borders a non-storable
 *   position reads a permanent boundary value that never reflects writes,
 *   so scanning it would re-queue its neighbours forever; vanilla escapes
 *   that loop only through its queue truncation. Excluding non-storable
 *   positions is what makes completion safe.</li>
 * </ul>
 *
 * <p>Vanilla's Manhattan update-range cap is replicated exactly
 * (17 when the 18-block area is loaded, else 15), as is the two-phase
 * shape of the update: a decrease pass that clears every cell whose light
 * was derived from the changed cell, then an increase pass that re-scans
 * the whole touched list and re-propagates from each cell's raw light.
 *
 * <p>The engine is deliberately <em>not</em> a Starlight/SWMR replacement:
 * it writes through vanilla's own light storage, keeps vanilla's save
 * format, and (via the mixin plugin) stands down entirely when a real
 * replacement engine — Pulsar, Alfheim, Phosphor, Hesperus — is present.
 */
public final class LightEngine {

    private LightEngine() {
    }

    /**
     * Exact port of vanilla {@code World.getRawLight(pos, lightType)}:
     * the light a position should hold given its own emission/opacity and
     * its neighbours' currently stored values.
     */
    public static int rawLight(LightVolume volume, boolean sky, int x, int y, int z) {
        if (sky && volume.canSeeSky(x, y, z)) {
            return 15;
        }
        int emission = sky ? 0 : volume.emission(x, y, z);
        int opacity = Math.max(1, volume.opacity(x, y, z));
        if (opacity >= 15) {
            return emission;
        }
        if (emission >= 14) {
            return emission;
        }
        int best = emission;
        for (int d = 0; d < 6; d++) {
            int neighbour = volume.getLight(x + DX[d], y + DY[d], z + DZ[d]) - opacity;
            if (neighbour > best) {
                best = neighbour;
            }
        }
        return best;
    }

    /**
     * Exact-shape port of vanilla {@code World.checkLightFor(lightType, pos)}
     * over a {@link LightVolume}. Returns false (and changes nothing) when
     * the 16-block area around the origin is not loaded, true otherwise —
     * the same contract as vanilla.
     */
    public static boolean checkLight(LightVolume volume, boolean sky, int x, int y, int z) {
        if (!volume.isAreaLoaded(x, y, z, 16)) {
            return false;
        }
        int updateRange = volume.isAreaLoaded(x, y, z, 18) ? 17 : 15;

        EntryQueue queue = new EntryQueue();
        int stored = volume.getLight(x, y, z);
        int raw = rawLight(volume, sky, x, y, z);

        if (raw > stored) {
            queue.add(pack(x, y, z), 0);
        } else if (raw < stored) {
            queue.add(pack(x, y, z), stored);
            int head = 0;
            while (head < queue.size()) {
                long packed = queue.position(head);
                int level = queue.level(head);
                head++;
                int px = unpackX(packed);
                int py = unpackY(packed);
                int pz = unpackZ(packed);
                if (volume.getLight(px, py, pz) == level) {
                    volume.setLight(px, py, pz, 0);
                    if (level > 0 && manhattan(px, py, pz, x, y, z) < updateRange) {
                        for (int d = 0; d < 6; d++) {
                            int nx = px + DX[d];
                            int ny = py + DY[d];
                            int nz = pz + DZ[d];
                            int cost = Math.max(1, volume.opacity(nx, ny, nz));
                            if (volume.canStore(nx, ny, nz)
                                    && volume.getLight(nx, ny, nz) == level - cost) {
                                queue.add(pack(nx, ny, nz), level - cost);
                            }
                        }
                    }
                }
            }
        }

        int head = 0;
        while (head < queue.size()) {
            long packed = queue.position(head);
            head++;
            int px = unpackX(packed);
            int py = unpackY(packed);
            int pz = unpackZ(packed);
            if (!volume.canStore(px, py, pz)) {
                continue;
            }
            int current = volume.getLight(px, py, pz);
            int recomputed = rawLight(volume, sky, px, py, pz);
            if (recomputed != current) {
                volume.setLight(px, py, pz, recomputed);
                if (recomputed > current && manhattan(px, py, pz, x, y, z) < updateRange) {
                    for (int d = 0; d < 6; d++) {
                        int nx = px + DX[d];
                        int ny = py + DY[d];
                        int nz = pz + DZ[d];
                        if (volume.canStore(nx, ny, nz)
                                && volume.getLight(nx, ny, nz) < recomputed) {
                            queue.add(pack(nx, ny, nz), 0);
                        }
                    }
                }
            }
        }
        return true;
    }

    private static int manhattan(int ax, int ay, int az, int bx, int by, int bz) {
        return Math.abs(ax - bx) + Math.abs(ay - by) + Math.abs(az - bz);
    }

    // BlockPos.toLong-compatible packing (x 26 bits @38, y 12 bits @26,
    // z 26 bits @0, sign-extended on unpack).
    static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (y & 0xFFF) << 26) | (z & 0x3FFFFFF);
    }

    static int unpackX(long packed) {
        return (int) (packed >> 38);
    }

    static int unpackY(long packed) {
        return (int) (packed << 26 >> 52);
    }

    static int unpackZ(long packed) {
        return (int) (packed << 38 >> 38);
    }

    private static final int[] DX = {-1, 1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, -1, 1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, -1, 1};

    /** Growable FIFO of (packed position, level) pairs; level is only read by the decrease pass. */
    private static final class EntryQueue {
        private long[] positions = new long[256];
        private int[] levels = new int[256];
        private int size;

        void add(long position, int level) {
            if (size == positions.length) {
                int bigger = positions.length * 2;
                long[] newPositions = new long[bigger];
                int[] newLevels = new int[bigger];
                System.arraycopy(positions, 0, newPositions, 0, size);
                System.arraycopy(levels, 0, newLevels, 0, size);
                positions = newPositions;
                levels = newLevels;
            }
            positions[size] = position;
            levels[size] = level;
            size++;
        }

        int size() {
            return size;
        }

        long position(int index) {
            return positions[index];
        }

        int level(int index) {
            return levels[index];
        }
    }
}
