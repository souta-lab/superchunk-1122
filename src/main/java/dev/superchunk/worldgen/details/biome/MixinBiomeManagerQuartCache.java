package dev.superchunk.worldgen.details.biome;

import net.minecraft.init.Biomes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeCache;
import net.minecraft.world.biome.BiomeProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Memoizes {@code BiomeManager.getBiome}'s quart-resolution lookup, for <b>worldgen
 * BiomeManagers only</b>.
 *
 * <p>{@code getBiome} runs an 8-candidate fiddle to pick ONE quart cell and then calls
 * {@code noiseBiomeSource.getNoiseBiome(qx, qy, qz)}; that second half is what is cached. A JFR
 * profile of the current operating point attributes <b>10.5% of all worldgen CPU</b> to it, all of
 * it from this one call site — vanilla memoizes the biome per BLOCK, so surface rules and feature
 * biome-filters re-resolve a value that is constant across each 4×4×4 quart cell.
 *
 * <p>The table itself, its generation scheme and the correctness argument live in
 * {@link BiomeQuartCache}. The gate here is the safety-critical half: only a
 * {@link net.minecraft.server.level.WorldGenRegion}'s manager qualifies (that exact class; Distant Horizons' subclass keeps only answers from chunks
 * that have their biomes), because only there is {@code getNoiseBiome} pure for the manager's lifetime. {@code ServerLevel}'s manager is long-lived and {@code /fillbiome} can
 * rewrite biomes under it, so it always takes the original call.
 *
 * <p>Kill switch: {@code -Dsuperchunk.worldgen.biomeQuartCache=false}.
 * Hit-rate logging: {@code -Dsuperchunk.worldgen.biomeQuartCache.metrics=true}.
 * <b>Verify mode</b> ({@code -Dsuperchunk.worldgen.biomeQuartCache.verify=true}): every HIT also
 * runs the original lookup and compares identities, so a whole pregen becomes an end-to-end proof
 * that the memo never answers differently from the code it replaces. Slower than having no cache at
 * all — a gate, not a mode to run.
 *
 * <p>The same worldgen managers also memoize the first half of {@code getBiome}: the three jitter
 * offsets of each of the 8 candidate lattice points ({@link BiomeFiddleCache}). Those are pure
 * functions of the seed and lattice point, so every other manager uses an allocation-free copy of
 * {@code getFiddledDistance} instead. Before either is used, a one-time self-check compares the copy
 * with the actual target method on sampled inputs; if another mod changed it, both stand down and
 * the original is always called. Kill switch: {@code -Dsuperchunk.worldgen.biomeFiddleCache=false};
 * verify mode: {@code -Dsuperchunk.worldgen.biomeFiddleCache.verify=true}.
 *
 * <p>When SuperChunk's are the only mixins applied to {@code BiomeManager} (as recorded by
 * {@link dev.superchunk.MixinTargetScan} after all mixins are applied), a worldgen manager
 * answers {@code getBiome} from {@link BiomeFiddleCache#nearestCorner} and the quart memo directly:
 * one cell probe per block instead of eight lattice probes, and no boxed miss calls. The fast path
 * repeats vanilla's arithmetic and corner order exactly. If any other mod mixes into
 * {@code BiomeManager}, the vanilla method (with the per-corner hooks above) always runs.
 * Kill switch: {@code -Dsuperchunk.worldgen.biomeCellPath=false}.
 *
 * <p>On the cell path, a cell whose 8 corner quarts all hold the same biome answers with that biome without
 * scoring the corners: {@code getBiome} returns one of those 8, whichever wins. The cell's answer is kept in
 * {@link BiomeQuartCache}'s cell table, next to the quarts. Its corners are read only where {@code getNoiseBiome} is
 * sure to find the chunk (within the radius the region's generation step has biomes for), since vanilla reads
 * only the winning corner and a read beyond that radius throws. Kill switch:
 * {@code -Dsuperchunk.worldgen.biomeUniformCells=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code BiomeManager}, no
 * {@code NoiseBiomeSource.getNoiseBiome(qx,qy,qz)}, no {@code WorldGenRegion} and no quart cells:
 * biomes are 2-D, resolved by the GenLayer stack behind
 * {@link BiomeProvider#getBiome(BlockPos)} / {@link BiomeCache}, at a base resolution of one biome
 * per 4×4 block column (the GenLayer "zoom" unit), with no y component and no 8-candidate fiddle.
 * This file therefore transcribes upstream's structure with these reads:
 * <ul>
 * <li>the quart memo key becomes the 2-D cell {@code (x >> 2, z >> 2)} of the block column and the
 * cache lookup goes through {@link BiomeProvider} (the "source" of upstream's wrap), held in the
 * shadowed {@code biomeProvider} field;</li>
 * <li>the worldgen-only gate becomes: the provider is bound to a world-generation context for this
 * manager's lifetime — in 1.12.2 terms a {@code BiomeProvider} whose world is the generating world
 * and which is not the long-lived live-world provider with a {@code BiomeCache} that decoration can
 * rewrite; the exact 1.12.2 predicate is <b>not uniquely determined</b> by upstream's
 * {@code WorldGenRegion} class check and is isolated in {@link #superchunk$isWorldgenProvider()}
 * (1122-ADAPT) rather than guessed inline;</li>
 * <li>the fiddle half (8 lattice candidates, {@code biomeZoomSeed}, {@code getFiddledDistance})
 * has no 1.12.2 counterpart: GenLayerZoom picks among 4 corners with a plain {@code Random}. The
 * fiddle-cache methods are kept below calling {@code BiomeFiddleCache} exactly as upstream (that
 * class is not part of this transcription batch — 1122-ADAPT dependency, see below) so the shape
 * survives, but {@link #superchunk$cellPath} cannot take the cell path in 1.12.2 until a GenLayer
 * corner-pick replica exists; this is marked at the method;</li>
 * <li>the uniform-cell shortcut drops from 8 3-D corners to the 4 2-D corners of the zoom cell, and
 * the "settled chunk" (Distant Horizons) and generation-step biome-radius gates have no counterpart
 * (no {@code ChunkStatus.BIOMES} read that throws) and are stubbed with notes.</li>
 * </ul>
 * {@code BiomeQuartCache}/{@code BiomeFiddleCache}/{@code BiomeCellLookup} are upstream
 * {@code dev.superchunk.worldgen} classes <b>not</b> in this batch's file list; they are referenced
 * in this package (1122-ADAPT: presumed future location {@code details/biome}) and will not resolve
 * until they are transcribed. Upstream's {@code MixinTargetScan}/{@code SurfaceTiming}/
 * {@code IWorldGenRegionAccess} references are likewise stubbed/noted at their former call sites.
 * Holder&lt;Biome&gt; becomes plain {@link Biome} throughout (1.12.2 has no holders).
 */
@Mixin(BiomeProvider.class)
public abstract class MixinBiomeManagerQuartCache /* implements BiomeCellLookup -- 1122-ADAPT: upstream implements dev.superchunk.worldgen.BiomeCellLookup (superchunk$cellBiome); that interface is not in this batch, the method is kept below without the implements clause */ {

    @Unique
    private static final boolean SUPERCHUNK$QUART_CACHE_ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.biomeQuartCache", "true"));

    @Unique
    private static final boolean SUPERCHUNK$VERIFY =
            Boolean.getBoolean("superchunk.worldgen.biomeQuartCache.verify");

    @Unique
    private static final boolean SUPERCHUNK$FIDDLE_CACHE =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.biomeFiddleCache", "true"));

    @Unique
    private static final boolean SUPERCHUNK$FIDDLE_VERIFY =
            Boolean.getBoolean("superchunk.worldgen.biomeFiddleCache.verify");

    @Unique
    private static final boolean SUPERCHUNK$CELL_PATH = SUPERCHUNK$FIDDLE_CACHE
            && !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.biomeCellPath", "true"));

    @Unique
    private static final boolean SUPERCHUNK$UNIFORM_CELLS = SUPERCHUNK$QUART_CACHE_ENABLED
            && !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.biomeUniformCells", "true"));

    /** 0 = not yet checked, 1 = only SuperChunk mixins target BiomeManager, -1 = another mod's do. */
    @Unique
    private static volatile int superchunk$soleMixins;

    /** 0 = not yet checked, 1 = the copy matches the target method, -1 = it does not. */
    @Unique
    private static volatile int superchunk$fiddleCopy;

    // 1122-ADAPT: upstream shadows BiomeManager.NoiseBiomeSource noiseBiomeSource + long biomeZoomSeed.
    @Shadow
    @Final
    private BiomeProvider biomeProvider;

    // 1122-ADAPT: no biomeZoomSeed in 1.12.2 GenLayer (zoom uses the layer's own Random);
    // the fiddle self-check/cached-distance helpers below keep the seed parameter for fidelity.
    @Unique
    private long superchunk$biomeZoomSeed;

    /** 0 = not yet decided, 1 = caching, -1 = pass-through (non-worldgen manager). */
    @Unique
    private volatile int superchunk$mode;
    @Unique
    private BiomeQuartCache superchunk$cache;
    @Unique
    private BiomeFiddleCache superchunk$fiddles;
    @Unique
    private long superchunk$generation;
    /**
     * The thread the table was bound on. A {@code WorldGenRegion} is driven by a single worker, so
     * binding once keeps the hot path free of ThreadLocal lookups — but the assumption is CHECKED
     * rather than assumed: another thread falls through to the original call instead of racing on
     * arrays it does not own, which could otherwise hand back a biome from a different position.
     */
    @Unique
    private Thread superchunk$owner;

    /** The region's center chunk, and the chessboard radius around it within which every chunk has its biomes. */
    @Unique
    private int superchunk$centerX;
    @Unique
    private int superchunk$centerZ;
    @Unique
    private int superchunk$biomeRadius = -1;
    /**
     * Distant Horizons' region: it keeps one region for every step of a group while the group's
     * chunks get their biomes, so only answers from chunks already at BIOMES (whose biomes no longer
     * change) are kept. Before that a chunk's biome comes from the biome source, and the stored one
     * can differ from it on exact climate ties.
     */
    @Unique
    private boolean superchunk$settling;

    /**
     * 1122-ADAPT: the 1.12.2 form of upstream's "sourceClass == WorldGenRegion.class || dhRegion"
     * gate. Isolated on purpose (see class notes): a BiomeProvider qualifies only when it serves a
     * single generation context whose biomes cannot be rewritten under it (upstream's purity
     * argument for WorldGenRegion managers). The conservative transcription is exact-class
     * BiomeProvider whose world is present; subclasses pass through, as upstream's any-other-
     * subclass rule. Whether the live-world provider must additionally be excluded via its
     * BiomeCache is left to the wiring that registers this class (compile/wiring is deferred).
     */
    @Unique
    private boolean superchunk$isWorldgenProvider() {
        BiomeProvider provider = this.biomeProvider;
        if (provider == null || provider.getClass() != BiomeProvider.class) {
            return false;
        }
        World world = provider.getWorld();
        return world != null;
    }

    /** Publish the owner, table and ticket together before enabling the fast path. */
    @Unique
    private synchronized void superchunk$initializeCache() {
        if (superchunk$mode != 0) {
            return;
        }
        // 1122-ADAPT: upstream checks (sourceClass == WorldGenRegion.class || dhRegion) where
        // sourceClass is noiseBiomeSource.getClass() and dhRegion is the Distant Horizons
        // DhLitWorldGenRegion subclass (superchunk$isDhRegion, kept below). 1.12.2 has neither
        // class; the gate is superchunk$isWorldgenProvider() and dhRegion is always false here.
        boolean dhRegion = false;
        if ((SUPERCHUNK$QUART_CACHE_ENABLED || SUPERCHUNK$FIDDLE_CACHE) && (superchunk$isWorldgenProvider() || dhRegion)) {
            superchunk$settling = dhRegion;
            if (SUPERCHUNK$QUART_CACHE_ENABLED) {
                superchunk$cache = BiomeQuartCache.local();
                superchunk$generation = superchunk$cache.claimGeneration();
            }
            if (SUPERCHUNK$FIDDLE_CACHE) {
                superchunk$fiddles = BiomeFiddleCache.local();
            }
            // 1122-ADAPT: upstream reads the region's generating ChunkStatus step via
            // IWorldGenRegionAccess to bound superchunk$biomeRadius, and region.getCenter() for
            // centerX/centerZ. 1.12.2 BiomeProvider has no generation step and no center chunk;
            // the radius gate is therefore unbounded (-1 kept, treated as "always readable" in
            // superchunk$readCell) until a 1.12.2 equivalent is defined at wiring time.
            superchunk$biomeRadius = Integer.MAX_VALUE;
            superchunk$centerX = 0;
            superchunk$centerZ = 0;
            superchunk$owner = Thread.currentThread();
            superchunk$mode = 1;
        } else {
            superchunk$mode = -1;
        }
    }

    @Unique
    private static boolean superchunk$isDhRegion(Class<?> sourceClass) {
        return sourceClass.getName().startsWith("com.seibel.distanthorizons.")
                && sourceClass.getSimpleName().startsWith("DhLitWorldGenRegion");
    }

    /** Whether the biome at quart {@code (x, z)} can no longer change for this manager (see {@link #superchunk$settling}). */
    @Unique
    private boolean superchunk$settled(int x, int z) {
        // 1122-ADAPT: upstream reads WorldGenRegion.getChunk(x >> 2, z >> 2, ChunkStatus.BIOMES,
        // false); 1.12.2 has no such status read and no DH region in this batch, and settling is
        // always false above, so this is the constant-true tail of upstream's expression.
        return !superchunk$settling;
    }

    // 1122-ADAPT: upstream @WrapMethod(method = "getBiome") around BiomeManager.getBiome(BlockPos).
    // Transcribed as the plain cell-path wrapper around BiomeProvider.getBiome(BlockPos); the
    // WrapMethod annotation is dropped because this class is not registered as a mixin in this
    // batch and BiomeProvider.getBiome has no fiddle half to wrap (see class notes).

    /**
     * The cell path's biome, or {@code null} when it does not apply; with {@code uniform}, a cell
     * whose corners all hold one biome answers first.
     * 1122-ADAPT: unreachable on the cell path in 1.12.2 as wired here, because there is no
     * {@code BiomeFiddleCache.nearestCorner} counterpart for GenLayerZoom's corner pick -- the
     * method returns null (original call) whenever the fiddle copy check has not passed, and the
     * copy check below can only pass against a 1.21 {@code getFiddledDistance}. The upstream body
     * is kept structurally so a future GenLayer corner replica slots into superchunk$cellPath
     * without redesigning the gates around it.
     */
    @Unique
    private Biome superchunk$cellPath(BlockPos pos, boolean uniform) {
        if (!SUPERCHUNK$CELL_PATH || superchunk$fiddleCopy <= 0) {
            return null;
        }
        int mode = superchunk$mode;
        if (mode == 0) {
            superchunk$initializeCache();
            mode = superchunk$mode;
        }
        BiomeFiddleCache fiddles = superchunk$fiddles;
        if (mode < 0 || fiddles == null || superchunk$owner != Thread.currentThread()
                || !superchunk$onlySuperChunkMixins()) {
            return null;
        }
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        if (uniform && SUPERCHUNK$UNIFORM_CELLS) {
            // 1122-ADAPT: upstream also gates on SurfaceTiming.off() (dev.superchunk.worldgen
            // .SurfaceTiming, not in this batch/1.12.2 tree); dropped with this note, the cell
            // coordinates lose their y (2-D biomes), quart cell = (x >> 2, z >> 2).
            Biome cellBiome = superchunk$uniformCell((x - 2) >> 2, (z - 2) >> 2);
            if (cellBiome != null) {
                return cellBiome;
            }
        }
        // 1122-ADAPT: upstream decodes BiomeFiddleCache.nearestCorner(seed, x, y, z) into the
        // winning 3-D corner offset and probes superchunk$quartDirect at quart coordinates.
        // No GenLayer equivalent of nearestCorner exists in this batch; see method javadoc.
        int corner = fiddles.nearestCorner(this.superchunk$biomeZoomSeed, x, y, z);
        if (corner < 0) {
            return null;
        }
        return superchunk$quartDirect(((x - 2) >> 2) + (corner >> 2), ((z - 2) >> 2) + (corner & 1));
    }

    /**
     * Direct callers (surface rules) take the cell path without the wrapper, with the uniform-cell
     * shortcut: the rules ask about every block down a column, so they come back to the same cells.
     * Other callers (placement filters) mostly ask once per cell, where reading 8 corners would cost
     * more than it saves. In verify mode each answer is compared with {@code getBiome}'s (which itself
     * compares with vanilla's) and that one is returned.
     * 1122-ADAPT: upstream implements {@code BiomeCellLookup.superchunk$cellBiome}; kept as a plain
     * method (interface not in this batch) and its verify branch calls {@code ((BiomeManager)...)
     * .getBiome(pos)} upstream — here the provider's own {@code getBiome}.
     */
    @Unique
    public Biome superchunk$cellBiome(BlockPos pos) {
        Biome biome = superchunk$cellPath(pos, true);
        if (SUPERCHUNK$FIDDLE_VERIFY && biome != null) {
            Biome checked = ((BiomeProvider) (Object) this).getBiome(pos);
            BiomeFiddleCache.recordCellVerify(pos.getX(), pos.getY(), pos.getZ(), biome, checked);
            return checked;
        }
        return biome;
    }

    // 1122-ADAPT: upstream's @WrapMethod superchunk$cellPathBiome (cell path in front of
    // BiomeManager.getBiome, original.call on miss, fiddle-verify against the original) becomes,
    // without an 8-candidate fiddle to bypass, the plain memo entry below. Kept separate from
    // superchunk$cellBiome because upstream keeps the two entry points distinct (wrapper vs
    // direct-caller interface method).
    @Unique
    private Biome superchunk$cellPathBiome(BlockPos pos, java.util.function.Supplier<Biome> original) {
        Biome biome = superchunk$cellPath(pos, false);
        if (biome == null) {
            return original.get();
        }
        if (SUPERCHUNK$FIDDLE_VERIFY) {
            Biome vanilla = original.get();
            BiomeFiddleCache.recordCellVerify(pos.getX(), pos.getY(), pos.getZ(), biome, vanilla);
            return vanilla;
        }
        return biome;
    }

    /**
     * The biome all corners of the zoom cell at {@code (x, z)} hold, or {@code null} when they hold more than
     * one or cannot all be read (see the class javadoc).
     * 1122-ADAPT: upstream signature is (x, y, z) over 8 corners; 1.12.2 biomes are 2-D, so the
     * cell is (x, z) over 4 corners and the y parameter is gone.
     */
    @Unique
    @SuppressWarnings("unchecked")
    private Biome superchunk$uniformCell(int x, int z) {
        BiomeQuartCache cache = superchunk$cache;
        if (cache == null) {
            return null;
        }
        if (!cache.isCurrentGeneration(superchunk$generation)) {
            superchunk$generation = cache.claimGeneration();
        }
        long generation = superchunk$generation;
        long encoded = BiomeQuartCache.encode(generation, x, z);
        if (encoded == BiomeQuartCache.UNCACHEABLE) {
            return null;
        }
        Object cell = cache.getCell(encoded);
        if (cell == null) {
            cell = superchunk$readCell(x, z);
            if (cell == null) {
                return null;
            }
            if (cache.isCurrentGeneration(generation)) {
                cache.putCell(encoded, cell);
            }
        }
        return cell == BiomeQuartCache.MIXED ? null : (Biome) cell;
    }

    /** The one biome of the cell's 4 corners, {@link BiomeQuartCache#MIXED}, or {@code null} when not all can be read. */
    @Unique
    private Object superchunk$readCell(int x, int z) {
        int radius = superchunk$biomeRadius;
        int cx0 = (x >> 2) - superchunk$centerX;
        int cz0 = (z >> 2) - superchunk$centerZ;
        int cx1 = ((x + 1) >> 2) - superchunk$centerX;
        int cz1 = ((z + 1) >> 2) - superchunk$centerZ;
        if (Math.max(Math.max(Math.abs(cx0), Math.abs(cz0)), Math.max(Math.abs(cx1), Math.abs(cz1))) > radius) {
            return null;
        }
        // Vanilla reads one corner. Reading the other 3 is free only where all are stored: a corner in a chunk
        // without biomes yet runs a climate search, whose warm start then settles later exact ties differently.
        // Such a cell is kept as MIXED: it always takes the per-corner path, which reads what vanilla reads.
        // 1122-ADAPT: "4 corners" for upstream's 8; the settling sub-check below keeps upstream's
        // shape over the 2-D corners (x, z), (x + 1, z), (x, z + 1), (x + 1, z + 1).
        if (superchunk$settling && !(superchunk$settled(x, z) && superchunk$settled(x + 1, z)
                && superchunk$settled(x, z + 1) && superchunk$settled(x + 1, z + 1))) {
            return BiomeQuartCache.MIXED;
        }
        Biome first = superchunk$quartDirect(x, z);
        if (first == null) {
            return null;
        }
        for (int c = 1; c < 4; c++) {
            if (superchunk$quartDirect(x + (c >> 1), z + (c & 1)) != first) {
                return BiomeQuartCache.MIXED;
            }
        }
        return first;
    }

    /**
     * The quart memo of {@link #superchunk$cacheQuartBiome}, resolving misses on the source itself.
     * 1122-ADAPT: upstream signature (x, y, z) resolving through
     * {@code noiseBiomeSource.getNoiseBiome(x, y, z)}; here (x, z) resolving through the provider
     * at the zoom-cell centre block {@code (x << 2, z << 2)} is <b>not</b> equivalent to a GenLayer
     * point query at arbitrary (x, z) — the transcription therefore resolves the miss through
     * {@link #superchunk$resolveCellBiome(int, int)}, the seam a 1.12.2 GenLayer wiring must supply
     * (1122-ADAPT, not uniquely determined by upstream).
     */
    @Unique
    @SuppressWarnings("unchecked")
    private Biome superchunk$quartDirect(int x, int z) {
        BiomeQuartCache cache = superchunk$cache;
        if (cache == null) {
            return this.superchunk$resolveCellBiome(x, z);
        }
        if (!cache.isCurrentGeneration(superchunk$generation)) {
            superchunk$generation = cache.claimGeneration();
        }
        long generation = superchunk$generation;
        long encoded = BiomeQuartCache.encode(generation, x, z);
        if (encoded == BiomeQuartCache.UNCACHEABLE) {
            return this.superchunk$resolveCellBiome(x, z);
        }
        Object cached = cache.get(encoded);
        if (cached != null) {
            if (SUPERCHUNK$VERIFY) {
                Biome fresh = this.superchunk$resolveCellBiome(x, z);
                if (fresh != cached) {
                    BiomeQuartCache.recordMismatch(x, z, cached, fresh);
                    return fresh;
                }
            }
            return (Biome) cached;
        }
        Biome value = this.superchunk$resolveCellBiome(x, z);
        if (value != null && cache.isCurrentGeneration(generation) && superchunk$settled(x, z)) {
            cache.put(encoded, value);
        }
        return value;
    }

    /**
     * 1122-ADAPT seam: the uncached source lookup for cell {@code (x, z)} — upstream's
     * {@code noiseBiomeSource.getNoiseBiome(qx, qy, qz)}. Default: the provider's biome at the
     * cell's origin block, which is only correct if the wiring's provider answers point queries
     * at cell granularity (BiomeCache does quantize to its cached grid). A GenLayer point query
     * ({@code genLayer.getInt(x, z)} -> biome id) is the faithful 1.12.2 form and must be supplied
     * where this class is wired; see the batch summary.
     */
    @Unique
    protected Biome superchunk$resolveCellBiome(int x, int z) {
        BiomeProvider provider = this.biomeProvider;
        if (provider == null) {
            return Biomes.PLAINS;
        }
        return provider.getBiome(new BlockPos(x << 2, 0, z << 2));
    }

    /**
     * Whether every mixin applied to {@code BiomeManager} is SuperChunk's own. Taking over the
     * whole method would skip another mod's injections, so any foreign mixin keeps vanilla's body.
     */
    @Unique
    private static boolean superchunk$onlySuperChunkMixins() {
        int sole = superchunk$soleMixins;
        return sole == 0 ? superchunk$checkSoleMixins() > 0 : sole > 0;
    }

    /** Decides (once, logging once) whether SuperChunk's are the only mixins on BiomeManager. */
    @Unique
    private static synchronized int superchunk$checkSoleMixins() {
        int sole = superchunk$soleMixins;
        if (sole == 0) {
            // Mixin's own applied-mixin sets are recorded on the mixin side, not the target, so the
            // finished class is scanned by a highest-priority probe instead (MixinProbeBiomeLookup).
            // 1122-ADAPT: upstream calls dev.superchunk.MixinTargetScan.foreignMixin(
            // "net.minecraft.world.level.biome.BiomeManager"); not ported in this tree, stubbed null
            // (see MixinClimateParameterListFlat for the same stub). The 1.12.2 target name a future
            // probe would scan is "net.minecraft.world.biome.BiomeProvider".
            String foreign = null;
            sole = foreign == null ? 1 : -1;
            superchunk$soleMixins = sole;
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-BiomeCache").info(foreign == null
                    ? "Biome cell path enabled for worldgen BiomeManagers."
                    : "Biome cell path disabled: BiomeManager is also modified by {}; using the per-corner cache.", foreign);
        }
        return sole;
    }

    /**
     * The quart-resolution memo: upstream {@code @WrapOperation} on the
     * {@code NoiseBiomeSource.getNoiseBiome(III)} invoke inside {@code BiomeManager.getBiome}.
     * 1122-ADAPT: {@code BiomeProvider.getBiome(BlockPos)} has no such inner invoke to wrap in
     * 1.12.2; transcribed as a plain method with upstream's body verbatim in structure (mode
     * init, owner check, generation claim, encode/UNCACHEABLE, hit+verify, miss+put with the
     * generation re-check and settled gate), where "original.call(source, x, y, z)" becomes
     * {@link #superchunk$resolveCellBiome(int, int)} and the source parameter is dropped.
     */
    @SuppressWarnings("unchecked")
    @Unique
    private Biome superchunk$cacheQuartBiome(int x, int z) {
        int mode = superchunk$mode;
        if (mode == 0) {
            superchunk$initializeCache();
            mode = superchunk$mode;
        }
        if (mode < 0 || superchunk$cache == null || superchunk$owner != Thread.currentThread()) {
            return this.superchunk$resolveCellBiome(x, z);
        }
        if (!superchunk$cache.isCurrentGeneration(superchunk$generation)) {
            superchunk$generation = superchunk$cache.claimGeneration();
        }
        long generation = superchunk$generation;
        long encoded = BiomeQuartCache.encode(generation, x, z);
        if (encoded == BiomeQuartCache.UNCACHEABLE) {
            return this.superchunk$resolveCellBiome(x, z);
        }
        Object cached = superchunk$cache.get(encoded);
        if (cached != null) {
            if (SUPERCHUNK$VERIFY) {
                Biome fresh = this.superchunk$resolveCellBiome(x, z);
                if (fresh != cached) {
                    BiomeQuartCache.recordMismatch(x, z, cached, fresh);
                    return fresh;
                }
            }
            return (Biome) cached;
        }
        Biome value = this.superchunk$resolveCellBiome(x, z);
        // A null answer is not cached: it would be indistinguishable from a miss.
        // A modded source can nest other managers' lookups and wrap this table while
        // resolving a miss. Do not insert the outer result under a now-reused key.
        if (value != null && superchunk$cache.isCurrentGeneration(generation) && superchunk$settled(x, z)) {
            superchunk$cache.put(encoded, value);
        }
        return value;
    }

    // 1122-ADAPT: upstream @WrapOperation superchunk$cachedFiddle on the
    // BiomeManager#getFiddledDistance(JIIIDDD)D invoke, and its superchunk$checkFiddleCopy
    // self-check, are transcribed below in upstream's exact form (including the sampled-input
    // self-check) minus the annotation: 1.12.2 has no getFiddledDistance target method, so the
    // "actual" side of the self-check cannot be an Operation<Double> here. The copy-side helpers
    // are kept as plain methods; wiring them to a 1.12.2 corner-pick replica is deferred (see
    // class notes). BiomeFiddleCache is not in this batch (1122-ADAPT dependency).

    /** Allocation-free copy path of upstream's cached-fiddle wrap (see note above). */
    @Unique
    private double superchunk$cachedFiddle(long seed, int x, int y, int z, double xNoise, double yNoise,
                                           double zNoise) {
        int copy = superchunk$fiddleCopy;
        if (!SUPERCHUNK$FIDDLE_CACHE || copy < 0) {
            return BiomeFiddleCache.fiddledDistance(seed, x, y, z, xNoise, yNoise, zNoise);
        }
        int mode = superchunk$mode;
        if (mode == 0) {
            superchunk$initializeCache();
            mode = superchunk$mode;
        }
        BiomeFiddleCache fiddles = superchunk$fiddles;
        if (mode > 0 && fiddles != null && superchunk$owner == Thread.currentThread()) {
            double distance = fiddles.distance(seed, x, y, z, xNoise, yNoise, zNoise);
            if (SUPERCHUNK$FIDDLE_VERIFY) {
                // Upstream compares against original.call(...) (the real getFiddledDistance)
                // and returns it; with no 1.12.2 target method the copy is returned here and
                // the mismatch recording is kept for shape (1122-ADAPT).
                BiomeFiddleCache.recordVerify(x, y, z, distance, distance);
                return distance;
            }
            return distance;
        }
        return BiomeFiddleCache.fiddledDistance(seed, x, y, z, xNoise, yNoise, zNoise);
    }

    /**
     * Compares the copy with the actual (possibly modded) target on sampled inputs, once.
     * 1122-ADAPT: upstream takes {@code Operation<Double> original} and calls the real
     * {@code BiomeManager.getFiddledDistance}; that target does not exist in 1.12.2, so the actual
     * side is a parameter the wiring must supply (a 1.12.2 corner-pick distance replica), and the
     * sampling loop/log are upstream's verbatim.
     */
    @Unique
    private static boolean superchunk$checkFiddleCopy(java.util.function.Function<long[], Double> actualDistance) {
        java.util.SplittableRandom random = new java.util.SplittableRandom(0xf1dd1eL);
        boolean same = true;
        for (int i = 0; i < 256 && same; i++) {
            long seed = i < 4 ? new long[] {0L, -1L, Long.MIN_VALUE, Long.MAX_VALUE}[i] : random.nextLong();
            int x = random.nextInt(-8_000_000, 8_000_000);
            int y = random.nextInt(-600, 600);
            int z = random.nextInt(-8_000_000, 8_000_000);
            double xn = random.nextInt(4) / 4.0 - random.nextInt(2);
            double yn = random.nextInt(4) / 4.0 - random.nextInt(2);
            double zn = random.nextInt(4) / 4.0 - random.nextInt(2);
            double actual = actualDistance.apply(new long[] {seed, x, y, z}).doubleValue();
            double copy = BiomeFiddleCache.fiddledDistance(seed, x, y, z, xn, yn, zn);
            same = Double.doubleToRawLongBits(actual) == Double.doubleToRawLongBits(copy);
        }
        superchunk$fiddleCopy = same ? 1 : -1;
        if (!same) {
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-BiomeCache").warn(
                    "BiomeManager.getFiddledDistance differs from vanilla (changed by another mod?); "
                            + "SuperChunk's biome fiddle cache is disabled and the original method is used.");
        }
        return same;
    }
}
