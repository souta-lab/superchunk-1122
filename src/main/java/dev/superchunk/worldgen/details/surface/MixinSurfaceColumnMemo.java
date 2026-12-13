package dev.superchunk.worldgen.details.surface;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceTiming;

import dev.superchunk.worldgen.detailsimpl.surface.SurfaceColumn;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.chunk.ChunkPrimer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// 1122-ADAPT: transcribed from upstream dev.superchunk.mixin.MixinSurfaceColumnMemo. Upstream memoizes the
// anonymous BlockColumn (SurfaceSystem$1) inside SurfaceSystem.buildSurface, redirecting its
// ChunkAccess.getBlockState(BlockPos) / setBlockState(BlockPos, BlockState, boolean) calls on an exact-class
// ProtoChunk without below-zero retrogen, with ProtoChunkWrites heightmap writes in the set path. 1.12.2 has
// no BlockColumn, no ProtoChunk and no below-zero retrogen: generation reads/writes a ChunkPrimer through
// getBlockState(int x, int y, int z) / setBlockState(int x, int y, int z, IBlockState) (chunk-local coords,
// fixed height 256, minBuild 0). The memo is therefore re-targeted onto ChunkPrimer (@Mixin target read to
// the 1.12.2 class): same fields, epoch invalidation, verify mode, section-at-a-time reads (now a 16-high
// primer read band; a primer has no hasOnlyAir() section fast path, so the band is read block by block) and
// write-through update. Dropped with this note: the exact-class+retrogen gate (a primer is always exactly
// ChunkPrimer here -- kept as the exact-class check), ProtoChunkWrites.bind/set heightmap writes (no WG
// heightmaps on a primer), the isMoving flag and old-state return (ChunkPrimer.setBlockState is void).
// dev.superchunk.worldgen.ForeignHooks is an upstream dependency not ported in this tree; the section-hook
// scan below keeps its upstream shape (see superchunk$sectionsUnhooked).

/**
 * SuperChunk surface-build optimisation: write-through per-column block memo on the
 * anonymous {@code BlockColumn} inside {@code SurfaceSystem.buildSurface}
 * ({@code SurfaceSystem$1}).
 *
 * <p><b>Why.</b> The column scan reads every block from surface to minBuildHeight with a
 * ~1.9× amplification: each solid block is read once by the stone-depth LOOKAHEAD
 * (scanning down from the cursor) and again by the MAIN loop when the cursor reaches it;
 * the badlands/frozen-ocean extensions re-read on top. Every read pays the full
 * {@code ProtoChunk.getBlockState} palette decode (~23% of surface CPU). The memo makes
 * each (column, y) decode once.
 *
 * <p><b>Why bit-identical.</b> Within one column, every {@code BlockColumn} read of a
 * given y strictly precedes any write to that y (main scan writes only at the cursor
 * after reading it; the lookahead reads only below the cursor; both extensions
 * read-then-write descending) — and writes go through {@code setBlock}, which
 * write-through-updates the memo with the exact stored state ({@code PalettedContainer}
 * returns the identical canonical reference on re-read; the air-into-empty-section
 * early-return returns the same canonical AIR state a re-read would). Reads/writes are
 * wrapped AROUND the vanilla calls — heightmap updates, fluid post-processing marks and
 * light bookkeeping in {@code setBlockState} all run unchanged.
 *
 * <p><b>Safety gates.</b> Exact-class {@code ProtoChunk} only (excludes
 * {@code ImposterProtoChunk} and modded chunk classes), and no below-zero retrogen
 * (whose generation height-accessor differs from the chunk's). Column switch is detected
 * by (x,z) and invalidates via epoch bump (no per-column array clearing). The only
 * theoretical exposure is a modded {@code RuleSource} writing to the chunk directly
 * (bypassing the BlockColumn) mid-column — no known mod does this; kill-switch:
 * {@code -Dsuperchunk.worldgen.surfaceColumnMemo=false}.
 *
 * <p><b>A section at a time.</b> A miss reads the column's 16 blocks of that section at once, the way
 * {@code ProtoChunk.getBlockState} reads each ({@code hasOnlyAir}, then the section's {@code getBlockState}), into
 * the entries the memo does not hold yet. The invariant above makes the order of reads irrelevant: no block of the
 * column changes except through {@code setBlock}, which updates the memo. It stands down when another mod hooks
 * those reads; kill switch {@code -Dsuperchunk.worldgen.surfaceColumnMemo.sections=false}.
 *
 * <p>{@code @Redirect} rather than {@code @WrapOperation}: these run for every block of every column, and a wrapped
 * call passes its arguments to the original as an array.
 */
@Mixin(ChunkPrimer.class)
public abstract class MixinSurfaceColumnMemo {

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.worldgen.surfaceColumnMemo", "true"));
    /** Lockstep verify: every memo HIT is re-read from the chunk and compared by reference. */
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

    // 1122-ADAPT: ChunkAccess -> ChunkPrimer; Heightmap[] superchunk$heightmaps (ProtoChunkWrites) dropped.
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
    private boolean superchunk$usable;
    /** Misses read the column's whole section ({@link #superchunk$readSection}). */
    @Unique
    private boolean superchunk$sections;

    @Unique
    private void superchunk$initFor(ChunkPrimer chunk) {
        this.superchunk$chunk = chunk;
        // 1122-ADAPT: upstream exact-class ProtoChunk + no below-zero retrogen gate; a ChunkPrimer has no
        // retrogen variant, so only the exact-class half survives.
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

    /**
     * {@code ProtoChunk.getBlockState} for the column's 16 blocks of the section holding memo entry {@code idx}, into
     * the entries not held yet; returns entry {@code idx}. The memo spans whole sections: build limits are multiples of 16.
     */
    @Unique
    private IBlockState superchunk$readSection(ChunkPrimer chunk, int x, int y, int z, int idx) {
        // 1122-ADAPT: upstream read a LevelChunkSection (hasOnlyAir fast path stamping AIR, else per-block
        // section.getBlockState). A ChunkPrimer has no sections; the 16-high band is read block by block.
        IBlockState[] memo = this.superchunk$memo;
        int[] epochs = this.superchunk$epochs;
        int epoch = this.superchunk$epoch;
        int base = idx & ~15;
        int lx = x & 15;
        int lz = z & 15;
        for (int i = base; i < base + 16; i++) {
            if (epochs[i] != epoch) {
                memo[i] = chunk.getBlockState(lx, i, lz);
                epochs[i] = epoch;
            }
        }
        return memo[idx];
    }

    // 1122-ADAPT: upstream redirected ChunkAccess.getBlockState(BlockPos) inside the anonymous BlockColumn's
    // getBlock; here the read is ChunkPrimer.getBlockState(int,int,int) with chunk-local coordinates.
    @Redirect(
            method = "getBlockState",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/chunk/ChunkPrimer;getBlockState(III)Lnet/minecraft/block/state/IBlockState;"),
            require = 0)
    private IBlockState superchunk$memoGet(ChunkPrimer chunk, int x, int y, int z) {
        if (!SUPERCHUNK$ENABLED) {
            return chunk.getBlockState(x, y, z);
        }
        if (chunk != this.superchunk$chunk) {
            this.superchunk$initFor(chunk);
        }
        if (!this.superchunk$usable) {
            return chunk.getBlockState(x, y, z);
        }
        if (x != this.superchunk$x || z != this.superchunk$z) {
            this.superchunk$x = x;
            this.superchunk$z = z;
            this.superchunk$epoch++;
        }
        int idx = y - this.superchunk$minBuild;
        IBlockState[] memo = this.superchunk$memo;
        if (idx < 0 || idx >= memo.length) {
            return chunk.getBlockState(x, y, z); // 1122-ADAPT: out-of-range: vanilla air path
        }
        if (this.superchunk$epochs[idx] == this.superchunk$epoch) {
            IBlockState cached = memo[idx];
            if (SUPERCHUNK$VERIFY) {
                IBlockState actual = chunk.getBlockState(x, y, z);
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
            return cached;
        }
        if (this.superchunk$sections && (SurfaceTiming.off() & SurfaceTiming.COLUMN_SECTIONS) == 0) {
            return this.superchunk$readSection(chunk, x, y, z, idx);
        }
        IBlockState s = chunk.getBlockState(x, y, z);
        memo[idx] = s;
        this.superchunk$epochs[idx] = this.superchunk$epoch;
        return s;
    }

    // 1122-ADAPT: upstream redirected ChunkAccess.setBlockState(BlockPos, BlockState, boolean) returning the
    // old state, routing through ProtoChunkWrites.set when heightmaps were bound. ChunkPrimer.setBlockState
    // (x,y,z,state) is void with no heightmaps; the write-through memo update is unchanged.
    @Redirect(
            method = "setBlockState",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/chunk/ChunkPrimer;setBlockState(IIILnet/minecraft/block/state/IBlockState;)V"),
            require = 0)
    private void superchunk$memoSet(ChunkPrimer chunk, int x, int y, int z, IBlockState state) {
        chunk.setBlockState(x, y, z, state);
        if (SUPERCHUNK$ENABLED && this.superchunk$usable && chunk == this.superchunk$chunk
                && x == this.superchunk$x && z == this.superchunk$z) {
            int idx = y - this.superchunk$minBuild;
            if (idx >= 0 && idx < this.superchunk$memo.length) {
                this.superchunk$memo[idx] = state;
                this.superchunk$epochs[idx] = this.superchunk$epoch;
            }
        }
    }
}
