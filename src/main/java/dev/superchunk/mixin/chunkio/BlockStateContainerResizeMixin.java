package dev.superchunk.mixin.chunkio;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/**
 * q-superchunk-port-0271: palette resizes without a palette lookup per entry —
 * the 1.12.2 form of upstream's {@code MixinPalettedContainerDataCopy}.
 *
 * <p>1122-ADAPT: upstream injects into {@code PalettedContainer.Data.copyFrom},
 * which 1.12.2 does not have. The identical work happens in
 * {@code BlockStateContainer.onResize}: when a section's palette outgrows its
 * bit width, the container builds the next size and moves every entry across
 * (4,096 for blocks) by resolving each entry's state through the old palette
 * and asking the new palette for that state's id — for the linear palette that
 * {@code idFor} is a linear scan, so a resize costs 4,096 scans. Worldgen does
 * this constantly: every section starts as one value (air), so the first block
 * placed in it copies 4,096 entries that are all the same, and a busy section
 * resizes again at 17 values.
 *
 * <p>Here the new palette is asked once per distinct old id instead, at that
 * id's first entry, so it sees the same states in the same order and hands out
 * the same ids; later entries reuse the answer, which is what the palette
 * would return (asking for a state it holds changes nothing). A one-value
 * source needs a single question. Vanilla skips entries whose old id resolves
 * to a null state, leaving the fresh storage's zero there; id 0 of the new
 * palette is air by construction ({@code setBits} registers it first), so
 * resolving null to 0 writes the identical value.
 *
 * <p>Sources wider than 8 bits are the registry palette, whose per-entry
 * lookups are already O(1) global-id lookups; upstream excludes the wide case
 * too, so it takes vanilla's loop, as does a same-width resize (vanilla's
 * no-op path). Part of the chunkio group, so the plugin's CubicChunks /
 * UniversalTweaks stand-downs apply. Kill switch
 * {@code -Dsuperchunk.worldgen.paletteCopy=false} (upstream's switch name).
 */
@Mixin(BlockStateContainer.class)
public abstract class BlockStateContainerResizeMixin {

    @Unique
    private static final Logger SUPERCHUNK$LOGGER = LogManager.getLogger("SuperChunk-Worldgen");

    @Unique
    private static final boolean SUPERCHUNK$ENABLED =
            !"false".equalsIgnoreCase(System.getProperty("superchunk.worldgen.paletteCopy", "true"));

    /**
     * {@code -Dsuperchunk.worldgen.paletteCopy.verify=true}: after each fast copy, checks
     * every entry's state against the source palette's answer (upstream's verify shape).
     */
    @Unique
    private static final boolean SUPERCHUNK$VERIFY = Boolean.getBoolean("superchunk.worldgen.paletteCopy.verify");
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$APPLIED = new java.util.concurrent.atomic.AtomicLong();
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$CHECKED = new java.util.concurrent.atomic.AtomicLong();
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$BAD = new java.util.concurrent.atomic.AtomicLong();

    @Shadow
    protected BitArray storage;

    @Shadow
    protected IBlockStatePalette palette;

    @Shadow
    private int bits;

    @Shadow
    private void setBits(int bitsIn) {
        throw new AssertionError("mixin shadow");
    }

    @Inject(method = "onResize", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$copyByDistinctId(int bitsIn, IBlockState state, CallbackInfoReturnable<Integer> cir) {
        if (!SUPERCHUNK$ENABLED) {
            return;
        }
        final BitArray fromStorage = this.storage;
        final IBlockStatePalette fromPalette = this.palette;
        final int fromBits = this.bits;
        if (fromStorage == null || fromPalette == null || fromBits < 1 || fromBits > 8 || bitsIn == fromBits) {
            return;
        }
        this.setBits(bitsIn);
        final BitArray toStorage = this.storage;
        final IBlockStatePalette toPalette = this.palette;
        final int size = fromStorage.size();
        final int[] ids = new int[1 << fromBits];
        Arrays.fill(ids, -1);
        for (int i = 0; i < size; i++) {
            final int old = fromStorage.getAt(i);
            int id = ids[old];
            if (id < 0) {
                final IBlockState resolved = fromPalette.getBlockState(old);
                id = resolved == null ? 0 : toPalette.idFor(resolved);
                ids[old] = id;
            }
            toStorage.setAt(i, id);
        }
        if (SUPERCHUNK$VERIFY) {
            superchunk$verify(fromPalette, fromStorage, toPalette, toStorage);
        }
        if (SUPERCHUNK$APPLIED.incrementAndGet() == 1L) {
            SUPERCHUNK$LOGGER.info("[palette-copy] fast palette resize copy active (verify={})", SUPERCHUNK$VERIFY);
        }
        cir.setReturnValue(toPalette.idFor(state));
    }

    @Unique
    private void superchunk$verify(IBlockStatePalette from, BitArray fromStorage,
                                   IBlockStatePalette to, BitArray toStorage) {
        boolean ok = true;
        for (int i = 0; i < fromStorage.size(); i++) {
            // Match BlockStateContainer.get semantics: a null palette answer reads back as air.
            IBlockState expected = from.getBlockState(fromStorage.getAt(i));
            if (expected == null) {
                expected = net.minecraft.init.Blocks.AIR.getDefaultState();
            }
            IBlockState actual = to.getBlockState(toStorage.getAt(i));
            if (actual == null) {
                actual = net.minecraft.init.Blocks.AIR.getDefaultState();
            }
            if (expected != actual) {
                ok = false;
                break;
            }
        }
        final long n = SUPERCHUNK$CHECKED.incrementAndGet();
        if (!ok && SUPERCHUNK$BAD.incrementAndGet() <= 10) {
            SUPERCHUNK$LOGGER.error("[palette-copy] VERIFY MISMATCH copying {} entries", fromStorage.size());
        }
        if ((n & 0xFFFF) == 0) {
            SUPERCHUNK$LOGGER.info("[palette-copy] VERIFY: copies checked={} MISMATCHES={}", n, SUPERCHUNK$BAD.get());
        }
    }
}
