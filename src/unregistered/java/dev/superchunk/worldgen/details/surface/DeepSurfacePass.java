package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: transcribed from upstream dev.superchunk.worldgen.DeepSurfacePass. Upstream it works on a
// ProtoChunk's LevelChunkSection PalettedContainers (palette-entry swap of stone for the dominant answer,
// section counters, Lithium block tracking, WG heightmaps). 1.12.2 generation writes a ChunkPrimer: a raw
// char[] of global BLOCK_STATE_IDS ids (layout x << 12 | z << 8 | y, see FastChunkBuilder.primerData), with
// no sections, palettes, counters, heightmaps or Lithium tracking at this stage. The pass is therefore
// read onto the primer data directly:
//   * "section" = the 16-high band [sy, sy+16) of the primer (16 bands, y 0..255; minBuild is always 0);
//   * palette-entry swap = rewriting every primer entry of the band equal to stone's registry id to the
//     dominant answer's registry id (same final blocks; there is no palette order to preserve and no
//     counter to keep -- both materialise later when the Chunk is built from the primer);
//   * "D not in the palette yet" = D's id does not occur in the band yet (structured the same way);
//   * hasOnlyAir / "no stone in this section" = no stone id occurrence in the band;
//   * Heightmap[] maps (ProtoChunkWrites.bind) -> int[] columnTops (per-column first-available analogue);
//     null means "no heightmap constraint". 1.12.2 computeHeightmap runs on the finished Chunk, so the
//     heightmap argument of upstream's correctness proof does not bind here (1122-ADAPT);
//   * getPersistedStatus().heightmapsAfter() / Types.isOpaque().test(state) -> IBlockState.isOpaqueCube();
//   * LithiumBlockTracking.directWritesUnsafe()/trackBulk() and ForeignHooks (palette-swap hook scan) are
//     upstream dependencies not ported in this tree -- dropped here with this note (1122-ADAPT), the hook
//     scan names are kept in unhooked() below as a stub returning the upstream CLEAR decision shape.
// BlockState -> IBlockState; !isAir() -> block != Blocks.AIR; getFluidState().isEmpty() ->
// !getMaterial().isLiquid(); isRandomlyTicking() -> getBlock().getTickRandomly(); slf4j -> log4j;
// pattern-matching instanceof -> cast (Java 8 toolchain). FastChunkBuilder.primerData is already ported.

import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.ChunkPrimer;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The bottom of {@code MixinSurfaceSystemFast}'s surface pass, a section at a time. Below the preliminary surface, at a
 * height whose {@link DeepSurfaceRules} answer is known, all that pass does is replace the default block (stone) with
 * the answer. So each column is walked only down to {@link #walkLow}, and the rest is done here after the last column:
 * <ul>
 *   <li>a section whose heights all answer the same state D for every column swaps the palette entry of stone for D
 *       (the storage is untouched, so every stone becomes D) when D is not in the palette yet;</li>
 *   <li>a section where D is most heights' answer and the rest always give a state (the bedrock floor) swaps, then
 *       writes the other answers over the former stone of those heights;</li>
 *   <li>any other section writes each stone block with an answer through {@code LevelChunkSection.setBlockState}.</li>
 * </ul>
 * Sections whose answers are all nothing, or stone itself (the end's end stone), are not read at all.
 *
 * <p>The same final blocks, counters and heightmaps as the column walk; only the in-memory palette order differs, and
 * saving repacks it. Why the order of the writes doesn't matter:
 * <ul>
 *   <li>Nothing else in the pass reads or writes these blocks after the walk passes them: the walk stops above them,
 *       the extensions touch only blocks at or above the preliminary surface, and no rule reads blocks.</li>
 *   <li>Answers are solid, fluid-free states that count in every heightmap the pass updates, as stone does, and every
 *       height done here is below each of the column's heightmaps when its walk starts. A heightmap only moves down
 *       to the highest counting block left, which these remain, so the column walk's writes here never moved a
 *       heightmap, and these don't either.</li>
 *   <li>No answer has a fluid, so there are no post-processing marks.</li>
 * </ul>
 * A swap keeps the section's counters (it is told how many blocks changed) and Lithium's block tracking
 * ({@code trackBulk}); it stands down where another mod hooks section writes. Kill switch
 * {@code -Dsuperchunk.worldgen.deepSurfacePass=false}.
 *
 * <p><b>1.12.2 transcription notes.</b> See the file-header 1122-ADAPT block: sections/palettes/counters/
 * heightmaps/Lithium tracking do not exist on a {@link ChunkPrimer}; the band-wise id rewrite below produces
 * the same final primer contents as upstream's palette swap produces in its sections.
 */
public final class DeepSurfacePass {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.deepSurfacePass", "true"));
    public static final boolean STATS = Boolean.getBoolean("superchunk.worldgen.deepSurfacePass.stats");

    private static volatile byte hooks;
    private static final AtomicLong SWAPPED = new AtomicLong();
    private static final AtomicLong SWAPPED_MIXED = new AtomicLong();
    private static final AtomicLong BY_BLOCK = new AtomicLong();
    private static final AtomicLong WRITES = new AtomicLong();

    // 1122-ADAPT: ProtoChunk -> ChunkPrimer, plus the chunk's world base coordinates (upstream read them
    // from chunk.getPos()) for DeepSurfaceRules.resolve.
    private final ChunkPrimer chunk;
    private final int baseX;
    private final int baseZ;
    private final DeepSurfaceRules.Table table;
    private final IBlockState stone;
    private final DeepSurfaceRules.Randoms randoms;
    // 1122-ADAPT: Heightmap[] maps -> per-column tops (x << 4 | z), the first-available analogue; may be null.
    private final int[] maps;
    private final boolean swaps;
    // per column (x << 4 | z): the lowest height its walk does; heights below it are done here
    private final int[] walkLow = new int[256];
    private int minWalkLow = Integer.MAX_VALUE;
    private int maxWalkLow = Integer.MIN_VALUE;

    private DeepSurfacePass(ChunkPrimer chunk, int baseX, int baseZ, DeepSurfaceRules.Table table, IBlockState stone,
                            DeepSurfaceRules.Randoms randoms, int[] maps, boolean swaps) {
        this.chunk = chunk;
        this.baseX = baseX;
        this.baseZ = baseZ;
        this.table = table;
        this.stone = stone;
        this.randoms = randoms;
        this.maps = maps;
        this.swaps = swaps;
    }

    private static boolean unhooked() {
        // 1122-ADAPT: upstream scanned for foreign hooks on LevelChunkSection#setBlockState /
        // PalettedContainer#getAndSet[Unchecked] / PalettedContainer#set via dev.superchunk.worldgen.ForeignHooks
        // (not ported in this tree) and stood down from the palette swap when another mod hooked them. A
        // ChunkPrimer has no paletted writes anyone hooks the same way; the scan is stubbed to CLEAR and the
        // upstream hook names are kept here for the wiring pass:
        //   "net.minecraft.world.level.chunk.LevelChunkSection#setBlockState",
        //   "net.minecraft.world.level.chunk.PalettedContainer#getAndSet",
        //   "net.minecraft.world.level.chunk.PalettedContainer#getAndSetUnchecked",
        //   "net.minecraft.world.level.chunk.PalettedContainer#set"
        byte state = hooks;
        if (state == 0) {
            state = 1; // ForeignHooks.CLEAR
            hooks = state;
        }
        return state == 1;
    }

    private static boolean solid(IBlockState state) {
        // 1122-ADAPT: !state.isAir() -> block != Blocks.AIR (the mechanical transcription produced
        // "!state.getBlock() == Blocks.AIR", which does not parse as intended; written out here).
        return state.getBlock() != Blocks.AIR && !state.getMaterial().isLiquid();
    }

    /**
     * The pass for this chunk, or {@code null} to walk every column to the bottom. {@code maps} are the heightmaps
     * {@link ProtoChunkWrites#bind} returned, in the order of the chunk status's heightmap set.
     *
     * <p><b>1.12.2:</b> {@code maps} is the per-column tops array (or null); the persisted-status heightmap-set
     * check becomes an opaque-cube check on stone and every answer state (see header).
     */
    public static DeepSurfacePass begin(ChunkPrimer chunk, int baseX, int baseZ, int[] maps, DeepSurfaceRules.Table table,
                                        IBlockState stone, DeepSurfaceRules.Randoms randoms) {
        // 1122-ADAPT: upstream also stood down on LithiumBlockTracking.directWritesUnsafe() (dependency not
        // ported in this tree; a ChunkPrimer has no Lithium block tracking to desync). Dropped with this note.
        if (!ENABLED || (SurfaceTiming.off() & SurfaceTiming.DEEP_PASS) != 0 || table == null || table.answers() == null
                || !solid(stone)) {
            return null;
        }
        // 1122-ADAPT: upstream checked stone and every answer against each persisted heightmap type's opacity
        // predicate (chunk.getPersistedStatus().heightmapsAfter(), type.isOpaque().test(state)). 1.12.2 has one
        // heightmap notion, computed later from the Chunk; the surviving check is opaque-cube on every state.
        if (!stone.isOpaqueCube()) {
            return null;
        }
        for (IBlockState state : table.states()) {
            if (!solid(state) || !state.isOpaqueCube()) {
                return null;
            }
        }
        return new DeepSurfacePass(chunk, baseX, baseZ, table, stone, randoms, maps, unhooked());
    }

    /**
     * The lowest height the walk of column (x, z) (chunk-local) does: below the preliminary surface ({@code deepBelow}),
     * below every unknown answer, and below each of the column's heightmaps as they stand now.
     */
    public int walkLow(int x, int z, int deepBelow, int minBuild) {
        int low = Math.min(deepBelow, this.table.minUnknown());
        // 1122-ADAPT: upstream took min over map.getFirstAvailable(x, z) for each WG heightmap; here the
        // per-column tops array (or none) is the surviving analogue.
        if (this.maps != null) {
            low = Math.min(low, this.maps[x << 4 | z]);
        }
        low = Math.max(low, minBuild);
        this.walkLow[x << 4 | z] = low;
        this.minWalkLow = Math.min(this.minWalkLow, low);
        this.maxWalkLow = Math.max(this.maxWalkLow, low);
        return low;
    }

    /** After the last column: every height below its column's {@link #walkLow}. */
    public void run() {
        // 1122-ADAPT: upstream iterated section indices from the chunk's section holding maxWalkLow-1 down to
        // section 0 (getSectionIndex/getSectionYFromSectionIndex, minBuild from getMinBuildHeight()). A
        // ChunkPrimer is 16 bands of 16, y 0..255, minBuild always 0.
        int minBuild = 0;
        char[] data = FastChunkBuilder.primerData(this.chunk);
        if (data == null) {
            // 1122-ADAPT: without the raw primer array the band rewrite cannot run; upstream had no such
            // failure mode (its sections always exist). Fall back to per-block primer writes in writeHeight
            // by passing a null data array through (swap() then declines).
            data = null;
        }
        int stoneId = Block.BLOCK_STATE_IDS.get(this.stone);
        for (int si = Math.max(minBuild, this.maxWalkLow - 1) >> 4; si >= 0; si--) {
            int sy = si << 4;
            int top = sy + 15;
            Object[] answers = new Object[16];
            boolean any = false;
            for (int k = 0; k < 16; k++) {
                answers[k] = this.table.at(sy + k);
                any |= answers[k] != DeepSurfaceRules.NONE && answers[k] != this.stone;
            }
            if (!any || this.maxWalkLow <= sy) {
                continue; // nothing to write, or every column walked this whole section
            }
            // 1122-ADAPT: upstream read the LevelChunkSection, skipped an all-air one, and found stone's
            // palette id (standing down entirely on a GlobalPalette). Here the band is scanned in the primer
            // data: no stone id in the band means the same "nothing to write" outcome.
            if (data != null && !bandContains(data, sy, stoneId)) {
                continue; // no stone in this section
            }
            IBlockState d = this.swaps && data != null && this.minWalkLow > top ? swapState(answers, data, sy) : null;
            if (d != null) {
                swap(data, sy, stoneId, d);
                boolean mixed = false;
                for (int k = 0; k < 16; k++) {
                    if (answers[k] != d) {
                        mixed = true;
                        writeHeight(sy + k, answers[k], d);
                    }
                }
                if (STATS) {
                    (mixed ? SWAPPED_MIXED : SWAPPED).incrementAndGet();
                }
            } else {
                for (int k = 0; k < 16; k++) {
                    if (answers[k] != DeepSurfaceRules.NONE && answers[k] != this.stone) {
                        writeHeight(sy + k, answers[k], this.stone);
                    }
                }
                if (STATS) {
                    BY_BLOCK.incrementAndGet();
                }
            }
        }
    }

    /** Whether the primer band at y {@code sy..sy+15} holds any entry with registry id {@code id}. */
    private static boolean bandContains(char[] data, int sy, int id) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int base = (x << 12) | (z << 8) | sy;
                for (int y = 0; y < 16; y++) {
                    if (data[base + y] == id) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * The state to swap stone for in a section every column leaves to this pass: the most common answer, if it is a
     * state that is not stone and not in the palette yet, answers at least half the heights, and every other height
     * always gives a state (so no former stone has to become stone again).
     */
    private IBlockState swapState(Object[] answers, char[] data, int sy) {
        IBlockState best = null;
        int bestCount = 0;
        for (int k = 0; k < 16; k++) {
            // 1122-ADAPT: pattern-matching instanceof -> cast.
            if (answers[k] instanceof IBlockState && answers[k] != best) {
                IBlockState state = (IBlockState) answers[k];
                int count = 0;
                for (Object answer : answers) {
                    count += answer == state ? 1 : 0;
                }
                if (count > bestCount) {
                    best = state;
                    bestCount = count;
                }
            }
        }
        if (best == null || best == this.stone || bestCount < 8) {
            return null;
        }
        for (Object answer : answers) {
            if (answer != best && !DeepSurfaceRules.alwaysState(answer)) {
                return null;
            }
        }
        // 1122-ADAPT: upstream rejected a best already in the section palette (its swap could not add it
        // without growing the container); here the check is whether best's id already occurs in the band.
        int bestId = Block.BLOCK_STATE_IDS.get(best);
        if (bestId >= 0 && bandContains(data, sy, bestId)) {
            return null;
        }
        return best;
    }

    /** Every stone in the section becomes {@code d}: stone's palette entry is replaced, ids and storage stay. */
    private void swap(char[] data, int sy, int stoneId, IBlockState d) {
        // 1122-ADAPT: upstream replaced stone's palette entry in the PalettedContainer (storage untouched),
        // adjusted tickingBlockCount when randomly-ticking differed, and called
        // LithiumBlockTracking.trackBulk(section, d, stone, count). A ChunkPrimer has no palette, counters or
        // tracking: the same final contents are reached by rewriting the band's stone-id entries to d's id.
        int dId = Block.BLOCK_STATE_IDS.get(d);
        int count = 0;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int base = (x << 12) | (z << 8) | sy;
                for (int y = 0; y < 16; y++) {
                    if (data[base + y] == stoneId) {
                        data[base + y] = (char) dId;
                        count++;
                    }
                }
            }
        }
        if (STATS) {
            WRITES.addAndGet(count);
        }
    }

    /**
     * Each column's block at height {@code y} that is {@code from} and below the column's walk gets the answer there,
     * unless that is nothing or {@code from} itself. {@code from} is stone, or the state a swap put in its place.
     */
    private void writeHeight(int y, Object answer, IBlockState from) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                // 1122-ADAPT: LevelChunkSection.get/setBlockState(x, y & 15, z) -> ChunkPrimer equivalents.
                if (y >= this.walkLow[x << 4 | z] || this.chunk.getBlockState(x, y, z) != from) {
                    continue;
                }
                Object state = DeepSurfaceRules.resolve(answer, this.baseX + x, y, this.baseZ + z, this.randoms);
                if (state != DeepSurfaceRules.NONE && state != from) {
                    this.chunk.setBlockState(x, y, z, (IBlockState) state);
                    if (STATS) {
                        WRITES.incrementAndGet();
                    }
                }
            }
        }
    }

    public static void report() {
        if (STATS) {
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Surface").info(
                    "[deep-surface-pass] sections swapped={} swapped+written={} written by block={} blocks changed={}",
                    SWAPPED.get(), SWAPPED_MIXED.get(), BY_BLOCK.get(), WRITES.get());
        }
    }
}
