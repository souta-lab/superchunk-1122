package dev.superchunk.worldgen;

import com.google.common.base.Predicate;
import dev.superchunk.lithium.FastMath;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.feature.WorldGenMinable;

import java.lang.reflect.Field;
import java.util.Random;

/**
 * Chunk-direct placement for vanilla 1.12.2 {@code WorldGenMinable.generate}
 * (PLAN.md §3-4(c) / §4.1-2, the OreRuns-equivalent item for this port).
 *
 * <p>Vanilla's loop resolves the chunk through {@code World.getBlockState} /
 * {@code World.setBlockState(pos, ore, 2)} for every candidate block of every
 * sphere. This class keeps vanilla's geometry, floating-point expressions,
 * iteration order and random draws statement-for-statement, and changes only
 * how a candidate block is reached:
 *
 * <ul>
 *   <li><b>Chunk-direct access:</b> the touched chunk is resolved once per chunk
 *       column through a per-call cache and read/written through
 *       {@code Chunk.getBlockState} / {@code Chunk.setBlockState} — the same
 *       storage, heightmap and skylight updates {@code World.setBlockState}
 *       performs, without the per-block chunk lookup, snapshot and
 *       notification plumbing.</li>
 *   <li><b>Row runs:</b> along the y and z axes the sphere test
 *       {@code s + d*d < 1.0} holds on one contiguous interval. Each interval is
 *       estimated in closed form and then confirmed/adjusted with the exact
 *       vanilla test (the test is monotone in {@code |k + 0.5 - c|}); if the
 *       estimate cannot be confirmed within a few steps the row falls back to
 *       the verbatim per-block scan, so the visited set is always exactly
 *       vanilla's.</li>
 * </ul>
 *
 * <p>Any block whose vanilla {@code World.setBlockState} call could do more
 * than the bare chunk write is routed back through the verbatim vanilla
 * statements for that block: y outside {@code [0, 256)}, an unloaded chunk
 * (vanilla would fail in {@code World.getBlockState} the same way), a
 * populated chunk (flag-2 client notification), or a light/opacity change
 * (vanilla's {@code checkLight}). The entry point also stands down entirely
 * for client worlds, snapshot capture and the debug world type, mirroring the
 * guards in {@code World.setBlockState} / {@code Chunk.getBlockState}.
 *
 * <p>Bit-exactness (verified in {@code MinableRunsTest} against a real vanilla
 * {@code WorldGenMinable}): identical final block states and heightmaps over
 * the touched chunks and an identical random-draw sequence.
 *
 * <p>Kill switch: {@code -Dsuperchunk.worldgen.minableFast=false}.
 */
public final class MinableRuns {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.minableFast", "true"));

    private MinableRuns() {
    }

    // ---- entry point -------------------------------------------------------

    private static final Field ORE_BLOCK_FIELD = findField("oreBlock", "field_175920_a");
    private static final Field COUNT_FIELD = findField("numberOfBlocks", "field_76541_b");
    private static final Field PREDICATE_FIELD = findField("predicate", "field_175919_c");

    private static Field findField(String name, String alias) {
        try {
            Field f;
            try {
                f = WorldGenMinable.class.getDeclaredField(name);
            } catch (NoSuchFieldException missing) {
                f = WorldGenMinable.class.getDeclaredField(alias);
            }
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Whether the fast path may run for this generator in this world. Any doubt
     * (fields unreadable, client world, snapshot capture, debug world type)
     * stands down to vanilla.
     */
    public static boolean applicable(WorldGenMinable generator, World world) {
        return ENABLED
                && ORE_BLOCK_FIELD != null && COUNT_FIELD != null && PREDICATE_FIELD != null
                && world != null && !world.isRemote
                && !world.captureBlockSnapshots
                && world.getWorldType() != WorldType.DEBUG_ALL_BLOCK_STATES;
    }

    /** Reads the generator's (immutable) configuration; null when unreadable. */
    public static Config configOf(WorldGenMinable generator) {
        try {
            return new Config(
                    (IBlockState) ORE_BLOCK_FIELD.get(generator),
                    COUNT_FIELD.getInt(generator),
                    castPredicate(PREDICATE_FIELD.get(generator)));
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Predicate<IBlockState> castPredicate(Object o) {
        return (Predicate<IBlockState>) o;
    }

    public record Config(IBlockState oreBlock, int numberOfBlocks, Predicate<IBlockState> predicate) {
    }

    // ---- the sphere test and its runs --------------------------------------

    /** Vanilla's per-axis test: {@code s + d*d < 1.0} with {@code d = (k + 0.5 - c) / r}. */
    static boolean inside(double s, int k, double c, double r) {
        double d = ((double) k + 0.5D - c) / r;
        return s + d * d < 1.0D;
    }

    /**
     * The {@code k} in {@code [min, max]} passing {@link #inside}, as
     * {@code lo << 32 | hi} ({@code lo > hi} when none), for {@code 0 <= s < 1}
     * and {@code r > 0}.
     *
     * <p>The passing set is one interval: {@code (k + 0.5 - c) / r} is monotone
     * in {@code k}, so its square falls then rises. The ends are estimated from
     * {@code r * sqrt(1 - s)} and confirmed with the exact test; both ends must
     * pass and the blocks just past them must fail. Any doubt (estimate off by
     * more than a few blocks, or a failed confirmation) falls back to scanning
     * the whole range with the exact test, which is exact by construction.
     */
    public static long run(double s, double c, double r, int min, int max) {
        double w = r * Math.sqrt(1.0D - s);
        double mid = c - 0.5D;
        int lo = MathHelper.ceil(mid - w);
        int hi = MathHelper.floor(mid + w);
        // Adjust the estimate with the exact test, a few steps at most.
        for (int step = 0; step < 8 && lo > min && inside(s, lo - 1, c, r); step++) {
            lo--;
        }
        for (int step = 0; step < 8 && lo <= max && !inside(s, lo, c, r); step++) {
            lo++;
        }
        for (int step = 0; step < 8 && hi < max && inside(s, hi + 1, c, r); step++) {
            hi++;
        }
        for (int step = 0; step < 8 && hi >= min && !inside(s, hi, c, r); step++) {
            hi--;
        }
        int clo = Math.max(lo, min);
        int chi = Math.min(hi, max);
        boolean known;
        if (clo <= chi) {
            known = inside(s, clo, c, r) && inside(s, chi, c, r)
                    && (clo <= min || !inside(s, clo - 1, c, r))
                    && (chi >= max || !inside(s, chi + 1, c, r));
        } else {
            // Claimed empty: the in-range integers nearest the centre are the
            // strongest candidates (the test is monotone in |k - mid|), so if
            // both fail, every block in range fails.
            int a = Math.max(min, Math.min(max, (int) Math.floor(mid)));
            int b = Math.max(min, Math.min(max, (int) Math.ceil(mid)));
            known = !inside(s, a, c, r) && !inside(s, b, c, r);
            if (known) {
                return pack(max + 1, max);
            }
        }
        if (!known) {
            clo = max + 1;
            chi = max;
            for (int k = min; k <= max; k++) {
                if (inside(s, k, c, r)) {
                    if (clo > max) {
                        clo = k;
                    }
                    chi = k;
                }
            }
        }
        return pack(clo, chi);
    }

    static long pack(int lo, int hi) {
        return (long) lo << 32 | (hi & 0xFFFFFFFFL);
    }

    public static int lo(long run) {
        return (int) (run >> 32);
    }

    public static int hi(long run) {
        return (int) run;
    }

    // ---- generation --------------------------------------------------------

    private static final ThreadLocal<dev.superchunk.lithium.ObjectPool<ChunkCache>> CHUNK_CACHE_POOL =
            ThreadLocal.withInitial(() -> new dev.superchunk.lithium.ObjectPool<>(4, ChunkCache::new));
    private static final ThreadLocal<dev.superchunk.lithium.ObjectPool<BlockPos.MutableBlockPos>> MUTABLE_POS_POOL =
            ThreadLocal.withInitial(() -> new dev.superchunk.lithium.ObjectPool<>(4, BlockPos.MutableBlockPos::new));

    /** Per-call chunk-column cache: a vein touches a handful of chunks. */
    private static final class ChunkCache {
        private Chunk last;
        private int lastX;
        private int lastZ;
        private final Chunk[] chunks = new Chunk[9];
        private final int[] xs = new int[9];
        private final int[] zs = new int[9];
        private int count;

        void reset() {
            this.last = null;
            this.count = 0;
            java.util.Arrays.fill(this.chunks, null);
        }

        Chunk get(World world, int cx, int cz) {
            if (last != null && cx == lastX && cz == lastZ) {
                return last;
            }
            for (int i = 0; i < count; i++) {
                if (xs[i] == cx && zs[i] == cz) {
                    last = chunks[i];
                    lastX = cx;
                    lastZ = cz;
                    return last;
                }
            }
            Chunk chunk = world.getChunk(cx, cz);
            if (chunk != null) {
                if (count < chunks.length) {
                    chunks[count] = chunk;
                    xs[count] = cx;
                    zs[count] = cz;
                    count++;
                }
                last = chunk;
                lastX = cx;
                lastZ = cz;
            }
            return chunk;
        }
    }

    /**
     * Statement-exact replica of {@code WorldGenMinable.generate} with
     * chunk-direct placement and row runs. Call only when
     * {@link #applicable} held and {@code config} came from {@link #configOf}.
     */
    public static boolean generate(World worldIn, Random rand, BlockPos position, Config config) {
        IBlockState oreBlock = config.oreBlock();
        int numberOfBlocks = config.numberOfBlocks();
        Predicate<IBlockState> predicate = config.predicate();

        float f = rand.nextFloat() * (float) Math.PI;
        double d0 = (double) ((float) (position.getX() + 8) + FastMath.sin(f) * (float) numberOfBlocks / 8.0F);
        double d1 = (double) ((float) (position.getX() + 8) - FastMath.sin(f) * (float) numberOfBlocks / 8.0F);
        double d2 = (double) ((float) (position.getZ() + 8) + FastMath.cos(f) * (float) numberOfBlocks / 8.0F);
        double d3 = (double) ((float) (position.getZ() + 8) - FastMath.cos(f) * (float) numberOfBlocks / 8.0F);
        double d4 = (double) (position.getY() + rand.nextInt(3) - 2);
        double d5 = (double) (position.getY() + rand.nextInt(3) - 2);

        // q-superchunk-port-0241 (C2ME alloc/object pooling): the per-vein
        // scratch objects come from a thread-local pool instead of being
        // allocated per call. ChunkCache is reset before release; the
        // mutable pos is fully overwritten by setPos on every use.
        ChunkCache cache = CHUNK_CACHE_POOL.get().acquire();
        BlockPos.MutableBlockPos mutable = MUTABLE_POS_POOL.get().acquire();
        try {
            return generatePooled(worldIn, rand, position, config, oreBlock, numberOfBlocks, predicate, d0, d1, d2, d3, d4, d5, cache, mutable);
        } finally {
            cache.reset();
            CHUNK_CACHE_POOL.get().release(cache);
            MUTABLE_POS_POOL.get().release(mutable);
        }
    }

    private static boolean generatePooled(World worldIn, Random rand, BlockPos position, Config config,
                                          IBlockState oreBlock, int numberOfBlocks, Predicate<IBlockState> predicate,
                                          double d0, double d1, double d2, double d3, double d4, double d5,
                                          ChunkCache cache, BlockPos.MutableBlockPos mutable) {

        for (int i = 0; i < numberOfBlocks; ++i) {
            float f1 = (float) i / (float) numberOfBlocks;
            double d6 = d0 + (d1 - d0) * (double) f1;
            double d7 = d4 + (d5 - d4) * (double) f1;
            double d8 = d2 + (d3 - d2) * (double) f1;
            double d9 = rand.nextDouble() * (double) numberOfBlocks / 16.0D;
            // q-superchunk-port-0241: the two vanilla statements evaluate the
            // identical sine; FastMath is bit-identical to MathHelper's table.
            double d10 = (double) (FastMath.sin((float) Math.PI * f1) + 1.0F) * d9 + 1.0D;
            double d11 = d10;
            int j = MathHelper.floor(d6 - d10 / 2.0D);
            int k = MathHelper.floor(d7 - d11 / 2.0D);
            int l = MathHelper.floor(d8 - d10 / 2.0D);
            int i1 = MathHelper.floor(d6 + d10 / 2.0D);
            int j1 = MathHelper.floor(d7 + d11 / 2.0D);
            int k1 = MathHelper.floor(d8 + d10 / 2.0D);
            double rx = d10 / 2.0D;
            double ry = d11 / 2.0D;

            for (int l1 = j; l1 <= i1; ++l1) {
                double d12 = ((double) l1 + 0.5D - d6) / rx;

                if (d12 * d12 < 1.0D) {
                    long ys = run(d12 * d12, d7, ry, k, j1);
                    for (int i2 = lo(ys), yEnd = hi(ys); i2 <= yEnd; ++i2) {
                        double d13 = ((double) i2 + 0.5D - d7) / ry;
                        long zs = run(d12 * d12 + d13 * d13, d8, rx, l, k1);
                        for (int j2 = lo(zs), zEnd = hi(zs); j2 <= zEnd; ++j2) {
                            place(worldIn, cache, mutable, l1, i2, j2, oreBlock, predicate);
                        }
                    }
                }
            }
        }

        return true;
    }

    /**
     * One candidate block, in vanilla's order: read the state, ask the block's
     * {@code isReplaceableOreGen} with the generator's predicate, and write the
     * ore. The write goes straight to the chunk unless a per-block vanilla
     * behaviour (see class javadoc) requires the verbatim statements.
     */
    private static void place(World worldIn, ChunkCache cache, BlockPos.MutableBlockPos mutable,
                              int x, int y, int z, IBlockState oreBlock, Predicate<IBlockState> predicate) {
        Chunk chunk = (y >= 0 && y < 256) ? cache.get(worldIn, x >> 4, z >> 4) : null;
        if (chunk == null || chunk.isPopulated()) {
            // Verbatim vanilla statements (also reproduces vanilla's failure
            // mode for an unloaded chunk, inside World.getBlockState).
            BlockPos blockpos = new BlockPos(x, y, z);
            IBlockState state = worldIn.getBlockState(blockpos);
            if (state.getBlock().isReplaceableOreGen(state, worldIn, blockpos, predicate)) {
                worldIn.setBlockState(blockpos, oreBlock, 2);
            }
            return;
        }
        mutable.setPos(x, y, z);
        IBlockState state = chunk.getBlockState(x, y, z);
        if (state.getBlock().isReplaceableOreGen(state, worldIn, mutable, predicate)) {
            if (oreBlock.getLightOpacity(worldIn, mutable) != state.getLightOpacity(worldIn, mutable)
                    || oreBlock.getLightValue(worldIn, mutable) != state.getLightValue(worldIn, mutable)) {
                // Vanilla would run checkLight for this block; keep its path.
                worldIn.setBlockState(new BlockPos(x, y, z), oreBlock, 2);
            } else {
                chunk.setBlockState(mutable, oreBlock);
            }
        }
    }
}
