package dev.superchunk.worldgen.detailsimpl.flat;

import dev.superchunk.worldgen.FastChunkBuilder;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.ChunkPrimer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The superflat layer fill, a layer at a time instead of a block at a time.
 *
 * <p><b>Why.</b> {@code FlatLevelSource.fillFromNoise} writes every block of every layer through
 * {@code ProtoChunk.setBlockState}, and updates the two worldgen heightmaps twice per block (once itself and
 * once inside {@code setBlockState}). For a tall preset that is most of the work of a chunk: a JFR profile of a
 * Tunnelers' Dream pregen (237 layers, 2026-12-02) put 48% of all worldgen thread time in that loop, a quarter
 * of it in {@code Heightmap.update}.
 *
 * <p><b>What.</b> Every chunk of a flat world gets the same column, so it is worked out once per generator and
 * world height ({@link Column}). For each layer, the block at x = 0, z = 0 is written with the section's own
 * {@code setBlockState}, exactly as the game writes it, and the other 255 entries of the layer get that
 * block's palette id in the bit storage directly. The section counters and Lithium's block-flag counters get
 * the same per-block increments the game's writes would make, and both heightmaps are set once.
 *
 * <p><b>Why identical.</b>
 * <ul>
 * <li>A layer is one block state at one y, so it is the 256 consecutive storage entries
 * {@code y * 256 .. y * 256 + 255}. The game writes them x-major from (0, 0); only the first write of a layer can
 * add a value to the palette, so only it can resize the container, and when it does, the layers below are
 * complete in both versions: the resize copies the same storage and builds the same palette. The other 255
 * writes find the value in the palette and change only their own entry, to the id the first one got.</li>
 * <li>Plain air layers are skipped. The game skips them in an all-air section ({@code ProtoChunk.setBlockState}
 * returns at once); in any other section air is already in the palette (a resize copies a section that still
 * has air in the rest of the layer) and every entry of the layer is still air, so the write changes nothing.</li>
 * <li>The game's counter arithmetic in {@code LevelChunkSection.setBlockState} for a write over air: one
 * non-empty block if the state is not empty, one ticking block if it also ticks randomly, one ticking fluid if
 * its fluid is not empty. (That is not what {@code recalcBlockCounts} computes for fluids, so the counters are
 * added, not recounted.)</li>
 * <li>Both heightmaps start all zero and get updates bottom-up, one block per y, so each column ends at one
 * above the highest layer that passes the heightmap's test; the scan-down branch of {@code Heightmap.update}
 * needs a second write at the same y and never runs. Every column is the same.</li>
 * </ul>
 * The fast path is taken only when that reasoning holds, checked before anything is written: a plain
 * {@code ProtoChunk} whose status adds only the two worldgen heightmaps, every section all air, both heightmaps
 * all zero, and the game's block-state palette strategy (so a layer is 256 consecutive entries). Otherwise the game's loop runs.
 *
 * <p><b>The layer list changes once.</b> The first time the world needs the biome's features,
 * {@code FlatLevelGeneratorSettings.adjustGenerationSettings} sets every layer that does not block motion (air, cave
 * air, structure void, plants without water...) to null in the generator's own list, and places those layers
 * with a fill-layer feature at the last decoration step instead, wherever there is still air. Fills running at
 * that moment, the game's and this one, see part of the list each; the feature makes the chunks the same after
 * decoration. The column is checked against the list on every fill, so it is rebuilt from the list with nulls
 * once that is done.
 *
 * <p>Kill switch {@code -Dsuperchunk.worldgen.flatFill=false}; verify mode
 * ({@code -Dsuperchunk.worldgen.flatFill.verify=true}) runs the game's loop on the chunk, fills a copy of its
 * sections this way, and compares palettes, storage, counters and heightmaps.
 *
 * <p><b>1.12.2 transcription notes.</b> 1.12.2 has no {@code ProtoChunk}/{@code LevelChunkSection}/
 * {@code PalettedContainer} at chunk-generation time and no worldgen heightmaps: the flat generator
 * ({@code ChunkProviderFlat.generateChunk}) produces a {@link ChunkPrimer} whose backing store is a raw
 * {@code char[]} of {@code BLOCK_STATE_IDS} ids (layout {@code x << 12 | z << 8 | y}), and palette packing /
 * ref-counts / the single heightmap are only materialised later when the {@code Chunk} is built from the
 * primer (see {@code FastChunkBuilder} in this port). The layer-at-a-time argument therefore becomes:
 * write the (0, y, 0) entry through {@code ChunkPrimer.setBlockState} exactly as the game does, then stamp
 * the resolved registry id into the other 255 primer slots of the layer directly. There are no section
 * counters or heightmap {@code long[]}s to maintain at this stage (the column still records the per-layer
 * counter contributions and the two heightmap tops, for verify mode and for a future Chunk-stage port).
 */
// 1122-ADAPT: slf4j -> log4j (1.12.2 project logging), Java 17 syntax (var, pattern-matching
// instanceof) downgraded to the Java 8 toolchain of this port. Logic below is upstream's.
public final class FlatFill {

    public static final boolean ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.flatFill", "true"));
    public static final boolean VERIFY = Boolean.getBoolean("superchunk.worldgen.flatFill.verify");

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-FlatFill");
    /** Game constants, in their own class so the storage helpers load without a booted game (FlatFillTest). */
    private static final class Game {
        // 1122-ADAPT: BlockState/Blocks.AIR.defaultBlockState() -> IBlockState/Blocks.AIR.getDefaultState().
        static final IBlockState AIR = Blocks.AIR.getDefaultState();
        // 1122-ADAPT: upstream pins EnumSet.of(OCEAN_FLOOR_WG, WORLD_SURFACE_WG) heightmap types and
        // checks ChunkStatus.heightmapsAfter(). 1.12.2 ChunkPrimer has no heightmaps and no such status;
        // eligibility instead requires a plain ChunkPrimer (see ineligible).
    }
    private static final int LAYER = 256;

    private static final AtomicLong FAST = new AtomicLong();
    private static final AtomicLong FALLBACK = new AtomicLong();
    private static final AtomicLong VERIFIED = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();
    private static final AtomicLong SKIPPED = new AtomicLong();

    private FlatFill() {
    }

    /** The column of one layer list at one world height, shared by every chunk; never changed once built. */
    public static final class Column {
        final List<IBlockState> source;
        final IBlockState[] states;
        final int minY;
        final int height;
        /** Per layer: what one write of it over air adds to the section's three counters. */
        final boolean[] nonEmpty;
        final boolean[] ticking;
        final boolean[] fluid;
        /** First and last section with a layer to write, or -1 when there is none. */
        final int firstSection;
        final int lastSection;
        /**
         * Raw data of the two heightmaps after the fill, or null where no layer passes (it stays all zero).
         * 1122-ADAPT: the two WG heightmaps do not exist on a 1.12.2 ChunkPrimer; what survives of this
         * part of the column is the pair of tops (floorTop/surfaceTop below), one above the highest
         * layer passing each test, exactly the quantity the upstream raw arrays encoded per column.
         */
        final int floorTop;
        final int surfaceTop;

        private Column(List<IBlockState> source, int minY, int height) {
            this.source = source;
            this.minY = minY;
            this.height = height;
            int n = Math.min(height, source.size());
            this.states = new IBlockState[n];
            this.nonEmpty = new boolean[n];
            this.ticking = new boolean[n];
            this.fluid = new boolean[n];
            int first = -1;
            int last = -1;
            int floorTop = -1;
            int surfaceTop = -1;
            // 1122-ADAPT: Heightmap.Types.*_WG.isOpaque() (a Predicate<BlockState>) ->
            // IBlockState.isOpaqueCube() for the ocean-floor test and the motion-blocking style
            // surface test (block material blocks movement / is not air-like) for the surface test.
            // Whether these are the exact vanilla 1.12.2 successors of the two WG heightmap tests is
            // NOT uniquely determined by the upstream code; see the summary note for this batch.
            for (int i = 0; i < n; i++) {
                IBlockState state = source.get(i);
                this.states[i] = state;
                if (state == null) {
                    continue;
                }
                if (state.isOpaqueCube()) {
                    floorTop = i;
                }
                if (!state.getMaterial().isLiquid() && state.getBlock() != Blocks.AIR
                        && state.getMaterial().blocksMovement()) {
                    surfaceTop = i;
                }
                if (state.getBlock() == Blocks.AIR) {
                    continue;
                }
                // 1122-ADAPT: BlockState.isEmpty()/isRandomlyTicking()/getFluidState().isEmpty()
                // -> block != AIR / block.getTickRandomly() / material.isLiquid().
                this.nonEmpty[i] = state.getBlock() != Blocks.AIR;
                this.ticking[i] = this.nonEmpty[i] && state.getBlock().getTickRandomly();
                this.fluid[i] = state.getMaterial().isLiquid();
                if (first < 0) {
                    first = i >> 4;
                }
                last = i >> 4;
            }
            this.firstSection = first;
            this.lastSection = last;
            this.floorTop = floorTop < 0 ? -1 : floorTop + 1;
            this.surfaceTop = surfaceTop < 0 ? -1 : surfaceTop + 1;
        }

        /** True when this column was built from exactly these layers for this world height. */
        boolean matches(List<IBlockState> layers, int minY, int height) {
            if (layers != this.source || minY != this.minY || height != this.height
                    || Math.min(height, layers.size()) != this.states.length) {
                return false;
            }
            for (int i = 0; i < this.states.length; i++) {
                if (layers.get(i) != this.states[i]) {
                    return false;
                }
            }
            return true;
        }

        // 1122-ADAPT: upstream heightmapRaw(height, value) built a SimpleBitStorage of
        // Mth.ceillog2(height + 1) bits x 256 columns filled with `value` and returned its raw longs.
        // 1.12.2 has no such storage on the primer; the equivalent content is the single integer
        // `value` itself (floorTop/surfaceTop above), so this helper is dropped, not transcribed.
    }

    /**
     * The column for these layers and this chunk's height: {@code cached} when it still matches, else a new one,
     * or null when the chunk's height cannot use one (a minimum build height that is not a multiple of 16).
     * 1122-ADAPT: upstream reads minY/height from {@code ChunkAccess.getMinBuildHeight()/getHeight()};
     * 1.12.2 worlds are always y in [0, 256), so the height is the constant 256 here.
     */
    public static Column column(Column cached, List<IBlockState> layers) {
        int minY = 0;
        int height = 256;
        if ((minY & 15) != 0 || (height & 15) != 0) {
            return null;
        }
        if (cached != null && cached.matches(layers, minY, height)) {
            return cached;
        }
        Column column = new Column(layers, minY, height);
        LOGGER.info("[SuperChunk-FlatFill] superflat layer fill: {} layers, sections {} to {}", column.states.length,
                column.firstSection, column.lastSection);
        return column;
    }

    /**
     * Null when the game's loop on {@code primer} would do exactly what {@link #fill} does (see the class comment),
     * else why not.
     * 1122-ADAPT: upstream checks ProtoChunk class + persisted status heightmaps + Lithium direct-write
     * safety + every section empty + both WG heightmaps all zero. On a 1.12.2 ChunkPrimer the surviving
     * form of that gate is: exact ChunkPrimer class, and every primer slot still air (the all-air check
     * that also covers "nothing written yet"). Lithium block tracking does not exist at the primer stage
     * in 1.12.2 (1122-ADAPT: LithiumBlockTracking.directWritesUnsafe() dropped with this note).
     */
    public static String ineligible(ChunkPrimer primer, Column column) {
        if (primer.getClass() != ChunkPrimer.class) {
            return "chunk class " + primer.getClass().getName();
        }
        char[] data = FastChunkBuilder.primerData(primer);
        if (data == null) {
            return "primer data unavailable";
        }
        char airId = (char) Block.BLOCK_STATE_IDS.get(Game.AIR);
        for (int i = 0; i < data.length; i++) {
            if (data[i] != airId) {
                return "primer slot " + i + " is not empty";
            }
        }
        return null;
    }

    /** Counts a chunk left to the game's loop, and logs the first. */
    public static void fellBack(String why) {
        if (FALLBACK.incrementAndGet() == 1) {
            LOGGER.info("[SuperChunk-FlatFill] first chunk left to the game's layer loop ({})", why);
        }
    }

    /** The layer fill of {@code primer}; false (and nothing changed) when the game's loop must run instead. */
    public static boolean fill(ChunkPrimer primer, Column column) {
        String why = ineligible(primer, column);
        if (why != null) {
            fellBack(why);
            return false;
        }
        for (int s = column.firstSection; s >= 0 && s <= column.lastSection; s++) {
            fillSection(primer, column, s);
        }
        // 1122-ADAPT: upstream then setRawData()s the two WG heightmaps from column.floorRaw /
        // surfaceRaw. A 1.12.2 ChunkPrimer carries no heightmaps (Chunk computes its single
        // heightmap from the primer states when built), so the tops in the column are realised
        // implicitly by the layer writes themselves; nothing further to stamp here.
        FAST.incrementAndGet();
        return true;
    }

    /** Section {@code s} of the column into an all-air {@code primer}. */
    static void fillSection(ChunkPrimer primer, Column column, int s) {
        int from = s << 4;
        int to = Math.min(from + 16, column.states.length);
        for (int i = from; i < to; i++) {
            IBlockState state = column.states[i];
            if (state == null || state.getBlock() == Blocks.AIR) {
                continue;
            }
            // the game's own write for the first block of the layer: palette growth, counters, other hooks
            // 1122-ADAPT: LevelChunkSection.setBlockState -> ChunkPrimer.setBlockState.
            primer.setBlockState(0, i, 0, state);
            fillRestOfLayer(primer, i);
            // 1122-ADAPT: upstream here also added the per-layer counter increments to the section and
            // reported the bulk write to LithiumBlockTracking.trackBulk. A ChunkPrimer has no counters
            // (they are derived by FastChunkBuilder when the Chunk is assembled) and 1.12.2 Lithium has
            // no primer-stage block tracking hook in this port, so both increments are dropped; the
            // column still records nonEmpty/ticking/fluid per layer for verify mode.
        }
    }

    /**
     * The other 255 entries of layer {@code y} of a 16 x 16 x 16 primer get the registry id of entry
     * (0, y, 0): what {@code getAndSetUnchecked} of that entry's value at each of them would leave, since
     * the value is in the palette already.
     * 1122-ADAPT: upstream operated on a PalettedContainer's BitStorage where a layer is 256 consecutive
     * entries {@code y * 256 ..}. Primer layout in 1.12.2 is {@code x << 12 | z << 8 | y}, so the layer's
     * slots are strided by 256 per z-step and 4096 per x-step; the id stamped is the char already written
     * at (0, y, 0) by the game's own setBlockState.
     */
    public static void fillRestOfLayer(ChunkPrimer primer, int y) {
        char[] data = FastChunkBuilder.primerData(primer);
        if (data == null) {
            // Fallback matching upstream's non-SimpleBitStorage branch: write through the public API.
            IBlockState state = primer.getBlockState(0, y, 0);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    if (x != 0 || z != 0) {
                        primer.setBlockState(x, y, z, state);
                    }
                }
            }
            return;
        }
        char id = data[y]; // (0 << 12) | (0 << 8) | y
        fillLayerRange(data, y, id);
    }

    /** The 255 non-origin slots of layer {@code y} in primer layout set to {@code id}. */
    static void fillLayerRange(char[] data, int y, char id) {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                if (x == 0 && z == 0) {
                    continue;
                }
                data[(x << 12) | (z << 8) | y] = id;
            }
        }
    }

    // 1122-ADAPT: upstream fillRange(BitStorage, from, to, id) word-packed the id into a
    // SimpleBitStorage's long[] (whole-word fast path, partial-word head/tail via set()). A 1.12.2
    // primer slot is one char in a char[], so there is no bit packing to accelerate at this stage;
    // the packing into BlockStateContainer.BitArray happens later in FastChunkBuilder. The word-level
    // helper is therefore not transcribed; fillLayerRange above is its primer-stage equivalent.

    // ---- verify mode -----------------------------------------------------------------------------------------

    /**
     * After the game's loop has filled {@code primer}: fill a fresh all-air primer this way and compare
     * it, and the expected heightmap tops, with what the game made.
     * 1122-ADAPT: upstream compared palettes, bit storage, section counters and both heightmap raw
     * arrays; here only the primer char[] (the whole state of a 1.12.2 primer) and the two tops survive.
     */
    public static void verify(ChunkPrimer primer, Column column) {
        String diff = compareAll(primer, column);
        long checked = VERIFIED.incrementAndGet();
        if (!diff.isEmpty() && MISMATCHES.incrementAndGet() <= 10) {
            LOGGER.error("[SuperChunk-FlatFill] VERIFY MISMATCH (status {}):{}", "primer", diff);
        }
        if (checked == 1 || (checked & 1023) == 0) {
            LOGGER.info("[SuperChunk-FlatFill] verify: chunks={} mismatches={} skipped={} {}", checked,
                    MISMATCHES.get(), SKIPPED.get(), stats());
        }
    }

    /**
     * Verify mode, after the game's loop: true when the layer list held {@code before} all through it and the
     * column was built from that list. False when the game changed the list meanwhile: the first time the world
     * needs the biome's features, {@code FlatLevelGeneratorSettings.adjustGenerationSettings} sets every layer that
     * does not block motion to null in the shared list and places those layers with a fill-layer feature at the
     * last decoration step instead. A fill running in that moment sees part of each, so there is no single list to
     * compare it with. (The fill-layer feature places those layers wherever there is still air, so the chunk
     * ends up the same either way.)
     * 1122-ADAPT: 1.12.2 ChunkProviderFlat has no such adjustGenerationSettings pass (its layer list is
     * fixed in FlatGeneratorInfo), so the "game moved the layers" case is not expected here; the check
     * is kept verbatim as the list-stability guard.
     */
    public static boolean listHeldDuring(Column column, List<IBlockState> layers, Object[] before) {
        boolean held = column.matches(layers, 0, 256) && before.length == layers.size();
        for (int i = 0; held && i < column.states.length; i++) {
            held = before[i] == column.states[i];
        }
        if (!held && SKIPPED.incrementAndGet() == 1) {
            LOGGER.info("[SuperChunk-FlatFill] verify: skipped chunk filled while the game was moving the layers "
                    + "that do not block motion into its fill-layer feature (once per world start)");
        }
        return held;
    }

    private static String compareAll(ChunkPrimer primer, Column column) {
        StringBuilder diff = new StringBuilder();
        ChunkPrimer ours = new ChunkPrimer();
        // A fresh ChunkPrimer is all air; fill it exactly as fill() would (eligibility is trivially met).
        for (int s = column.firstSection; s >= 0 && s <= column.lastSection; s++) {
            fillSection(ours, column, s);
        }
        char[] a = FastChunkBuilder.primerData(primer);
        char[] b = FastChunkBuilder.primerData(ours);
        if (a == null || b == null || !Arrays.equals(a, b)) {
            diff.append(" primer data differs;");
        }
        // Heightmap tops realised by the game's loop, recomputed from its primer, vs the column's.
        int floorTop = -1;
        int surfaceTop = -1;
        for (int y = 0; y < column.states.length; y++) {
            IBlockState state = primer.getBlockState(0, y, 0);
            if (state != null && state.isOpaqueCube()) {
                floorTop = y + 1;
            }
            if (state != null && !state.getMaterial().isLiquid() && state.getBlock() != Blocks.AIR
                    && state.getMaterial().blocksMovement()) {
                surfaceTop = y + 1;
            }
        }
        if (floorTop != column.floorTop || surfaceTop != column.surfaceTop) {
            diff.append(" heightmap tops differ; game ").append(floorTop).append('/').append(surfaceTop)
                    .append(", ours ").append(column.floorTop).append('/').append(column.surfaceTop).append(';');
        }
        return diff.toString();
    }

    // 1122-ADAPT: upstream compareSection/describe/compareHeightmap/allZero compared PalettedContainer
    // palette+storage+counters and heightmap longs; replaced by the primer/top comparison above.

    /** Chunks filled here and chunks handed back to the game's loop, for the log. */
    public static String stats() {
        return "fast=" + FAST.get() + " fallback=" + FALLBACK.get();
    }

    // 1122-ADAPT: the reflective primer-data accessor is FastChunkBuilder.primerData (already ported
    // in this tree, SRG/MCP field-name handling included); upstream reached the container storage
    // directly.
}
