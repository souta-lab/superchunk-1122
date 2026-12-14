package dev.superchunk.worldgen.details.surface;

import dev.superchunk.worldgen.FastChunkBuilder;
import dev.superchunk.worldgen.detailsimpl.surface.SurfaceMemoScope;
import dev.superchunk.worldgen.detailsimpl.surface.SurfaceTiming;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.ChunkPrimer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceColumnMemo. Upstream memoizes the
// anonymous BlockColumn (SurfaceSystem$1) inside SurfaceSystem.buildSurface, redirecting its
// ChunkAccess.getBlockState(BlockPos) / setBlockState(BlockPos, BlockState, boolean) calls on an exact-class
// ProtoChunk without below-zero retrogen, with ProtoChunkWrites heightmap writes in the set path. 1.12.2 has
// no BlockColumn, no ProtoChunk and no below-zero retrogen: generation reads/writes a ChunkPrimer through
// getBlockState(int x, int y, int z) / setBlockState(int x, int y, int z, IBlockState) (chunk-local coords,
// fixed height 256, minBuild 0).

/**
 * SuperChunk surface-build optimisation: write-through per-column block memo over
 * {@code ChunkPrimer} reads/writes, active only inside
 * {@code ChunkGeneratorOverworld.replaceBiomeBlocks} (see {@link SurfaceMemoScope} and
 * {@link MixinSurfaceColumnMemoScope}).
 *
 * <p><b>Why.</b> The 1.12.2 surface pass ({@code Biome.generateBiomeTerrain} and its
 * biome-specific overrides) scans every column from y=255 down, re-reading blocks with
 * the stone-depth lookahead: each solid block is read once by the lookahead and again
 * when the main cursor reaches it. Every read pays the full
 * {@code ChunkPrimer.getBlockState} id-table decode. The memo makes each (column, y)
 * decode once per column pass.
 *
 * <p><b>Why bit-identical.</b> Within the armed scope, every primer write routes
 * through {@code ChunkPrimer.setBlockState} (the only write API the surface pass has),
 * and the memo's write-through hook updates the memo entry with the exact stored state
 * at the same moment. Reads served from the memo therefore return the identical
 * canonical {@link IBlockState} reference a fresh decode would. Writers that bypass
 * {@code setBlockState} by poking the primer's raw data array (the GPU/CPU terrain
 * builders) all run BEFORE {@code replaceBiomeBlocks} in {@code generateChunk}, so no
 * in-scope staleness is possible. Kill switch:
 * {@code -Dsuperchunk.worldgen.surfaceColumnMemo=false}.
 *
 * <p><b>A section at a time.</b> A miss reads the column's 16 blocks of that section at
 * once, directly from the primer's raw data array (the verbatim body of
 * {@code ChunkPrimer.getBlockState}: {@code BLOCK_STATE_IDS.getByValue(data[x << 12 |
 * z << 8 | y])}, null mapping to the canonical AIR state). Reading the array directly —
 * rather than calling {@code getBlockState} — also keeps the fill path out of this
 * hook, so there is no re-entrancy. It stands down when another mod hooks those reads;
 * kill switch {@code -Dsuperchunk.worldgen.surfaceColumnMemo.sections=false}.
 *
 * <p><b>Firing-audit relocation (2026-12-13).</b> The previous form put two
 * {@code @Redirect}s on {@code ChunkPrimer} targeting INVOKE call sites of
 * {@code getBlockState}/{@code setBlockState} INSIDE {@code ChunkPrimer}'s own methods.
 * {@code ChunkPrimer} never calls its own accessors, so the injection-point count was
 * zero and the memo never engaged (silently, require = 0) — the audit's probe runs
 * confirmed zero hits across full world generation. Relocated to {@code @Inject} hooks
 * on the accessor methods themselves, gated by the {@code replaceBiomeBlocks} scope,
 * with a first-fire log line so a future silent death is visible in the boot log.
 */
@Mixin(ChunkPrimer.class)
public abstract class MixinSurfaceColumnMemo {

    @Unique
    private static final org.apache.logging.log4j.Logger SUPERCHUNK$LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Worldgen");

    @Unique
    private static final java.util.concurrent.atomic.AtomicBoolean SUPERCHUNK$LOGGED =
            new java.util.concurrent.atomic.AtomicBoolean();

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.surfaceColumnMemo", "true"));
    /** Lockstep verify: every memo HIT is re-read from the primer data and compared by reference. */
    @Unique
    private static final boolean SUPERCHUNK$VERIFY =
            Boolean.getBoolean("superchunk.worldgen.surfaceColumnMemo.verify");
    @Unique
    private static final boolean SUPERCHUNK$SECTIONS = SUPERCHUNK$ENABLED
            && Boolean.parseBoolean(System.getProperty("superchunk.worldgen.surfaceColumnMemo.sections", "true"));
    @Unique
    private static byte superchunk$sectionHooks;
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$HITS =
            new java.util.concurrent.atomic.AtomicLong();
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$MISMATCHES =
            new java.util.concurrent.atomic.AtomicLong();

    @Unique
    private ChunkPrimer superchunk$chunk;
    @Unique
    private IBlockState[] superchunk$memo;
    @Unique
    private int[] superchunk$epochs;
    @Unique
    private int superchunk$epoch;
    @Unique
    private int superchunk$minBuild;
    @Unique
    private int superchunk$x = Integer.MIN_VALUE;
    @Unique
    private int superchunk$z = Integer.MIN_VALUE;
    @Unique
    private int superchunk$directWriteGen;
    @Unique
    private boolean superchunk$usable;
    /** Misses read the column's whole section ({@link #superchunk$readSection}). */
    @Unique
    private boolean superchunk$sections;

    @Unique
    private void superchunk$initFor(ChunkPrimer chunk) {
        this.superchunk$chunk = chunk;
        // Exact-class gate: a primer subclass (modded) keeps vanilla behaviour.
        this.superchunk$usable = chunk.getClass() == ChunkPrimer.class;
        if (this.superchunk$usable) {
            this.superchunk$minBuild = 0;
            int h = 256;
            if (this.superchunk$memo == null || this.superchunk$memo.length != h) {
                this.superchunk$memo = new IBlockState[h];
                this.superchunk$epochs = new int[h];
            }
            // epoch is monotonic and NEVER reset: stale epochs[] entries from any earlier
            // chunk/column can never equal a future epoch (review hardening)
            this.superchunk$x = Integer.MIN_VALUE;
            this.superchunk$z = Integer.MIN_VALUE;
            this.superchunk$sections = SUPERCHUNK$SECTIONS && superchunk$sectionsUnhooked();
        }
    }

    @Unique
    private static boolean superchunk$sectionsUnhooked() {
        // 1122-ADAPT (q-0260): upstream probes dev.superchunk.worldgen.ForeignHooks.state(...)
        // over "ProtoChunk#getBlockState", "ChunkAccess#getSection" and
        // "LevelChunkSection#hasOnlyAir". No ForeignHooks port exists in this 1.12.2 tree;
        // like the sibling details mixins (MixinFlatLevelSourceFill, MixinHeightmapPrimeFast)
        // the probe is stubbed to CLEAR with the numeric values kept identical
        // (UNKNOWN=0 / CLEAR=1).
        byte state = superchunk$sectionHooks;
        if (state == 0) { // == ForeignHooks.UNKNOWN: stubbed CLEAR (see above)
            state = 1;    // == ForeignHooks.CLEAR
            superchunk$sectionHooks = state;
        }
        return state == 1; // == ForeignHooks.CLEAR
    }

    /** The verbatim ChunkPrimer.getBlockState body, read off the raw data array. */
    @Unique
    private static IBlockState superchunk$directRead(char[] data, int x, int y, int z) {
        IBlockState state = Block.BLOCK_STATE_IDS.getByValue(data[x << 12 | z << 8 | y]);
        return state == null ? Blocks.AIR.getDefaultState() : state;
    }

    /**
     * The column's 16 blocks of the section holding memo entry {@code idx}, into the
     * entries not held yet; returns entry {@code idx}. Reads the raw primer data
     * directly (no hook re-entry).
     */
    @Unique
    private IBlockState superchunk$readSection(char[] data, int x, int y, int z, int idx) {
        IBlockState[] memo = this.superchunk$memo;
        int[] epochs = this.superchunk$epochs;
        int epoch = this.superchunk$epoch;
        int base = idx & ~15;
        for (int i = base; i < base + 16; i++) {
            if (epochs[i] != epoch) {
                memo[i] = superchunk$directRead(data, x, i, z);
                epochs[i] = epoch;
            }
        }
        return memo[idx];
    }

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$memoGet(int x, int y, int z, CallbackInfoReturnable<IBlockState> cir) {
        if (!SUPERCHUNK$ENABLED) {
            return;
        }
        ChunkPrimer self = (ChunkPrimer) (Object) this;
        if (!SurfaceMemoScope.activeFor(self)) {
            return;
        }
        char[] data = FastChunkBuilder.primerData(self);
        if (data == null) {
            return; // raw access unavailable: vanilla path, no memo
        }
        if (self != this.superchunk$chunk) {
            this.superchunk$initFor(self);
        }
        if (!this.superchunk$usable) {
            return;
        }
        if (SUPERCHUNK$LOGGED.compareAndSet(false, true)) {
            SUPERCHUNK$LOGGER.info("[surfacememo] write-through column memo active (verify={})",
                    SUPERCHUNK$VERIFY);
        }
        int writeGen = SurfaceMemoScope.directWriteGen();
        if (x != this.superchunk$x || z != this.superchunk$z || writeGen != this.superchunk$directWriteGen) {
            this.superchunk$x = x;
            this.superchunk$z = z;
            this.superchunk$directWriteGen = writeGen;
            this.superchunk$epoch++;
        }
        int idx = y - this.superchunk$minBuild;
        IBlockState[] memo = this.superchunk$memo;
        if (idx < 0 || idx >= memo.length) {
            cir.setReturnValue(superchunk$directRead(data, x, y, z)); // == vanilla result
            return;
        }
        if (this.superchunk$epochs[idx] == this.superchunk$epoch) {
            IBlockState cached = memo[idx];
            if (SUPERCHUNK$VERIFY) {
                IBlockState actual = superchunk$directRead(data, x, y, z);
                long h = SUPERCHUNK$HITS.incrementAndGet();
                if (actual != cached) {
                    long m = SUPERCHUNK$MISMATCHES.incrementAndGet();
                    if (m <= 5) {
                        org.apache.logging.log4j.LogManager.getLogger("SuperChunk-SurfaceMemoVerify").warn(
                                "[surfaceMemo-verify] MISMATCH #{} at {}: memo={} actual={}", m, x + "," + y + "," + z, cached, actual);
                    }
                }
                if (h % 10_000_000L == 0L) {
                    org.apache.logging.log4j.LogManager.getLogger("SuperChunk-SurfaceMemoVerify").info(
                            "[surfaceMemo-verify] hits={} mismatches={}", h, SUPERCHUNK$MISMATCHES.get());
                }
            }
            cir.setReturnValue(cached);
            return;
        }
        if (this.superchunk$sections && (SurfaceTiming.off() & SurfaceTiming.COLUMN_SECTIONS) == 0) {
            cir.setReturnValue(this.superchunk$readSection(data, x, y, z, idx));
            return;
        }
        IBlockState s = superchunk$directRead(data, x, y, z);
        memo[idx] = s;
        this.superchunk$epochs[idx] = this.superchunk$epoch;
        cir.setReturnValue(s);
    }

    @Inject(method = "setBlockState", at = @At("RETURN"), require = 0)
    private void superchunk$memoSet(int x, int y, int z, IBlockState state, CallbackInfo ci) {
        if (!SUPERCHUNK$ENABLED || !this.superchunk$usable) {
            return;
        }
        ChunkPrimer self = (ChunkPrimer) (Object) this;
        if (self != this.superchunk$chunk || !SurfaceMemoScope.activeFor(self)) {
            return;
        }
        if (x == this.superchunk$x && z == this.superchunk$z) {
            int idx = y - this.superchunk$minBuild;
            if (idx >= 0 && idx < this.superchunk$memo.length) {
                this.superchunk$memo[idx] = state;
                this.superchunk$epochs[idx] = this.superchunk$epoch;
            }
        }
    }
}
