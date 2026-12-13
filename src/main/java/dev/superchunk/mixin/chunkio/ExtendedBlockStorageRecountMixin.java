package dev.superchunk.mixin.chunkio;

import dev.superchunk.chunkio.PaletteCounting;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * q-superchunk-port-0271: section block counting by palette id — the 1.12.2
 * form of upstream's {@code MixinPalettedContainerCount}.
 *
 * <p>1122-ADAPT: upstream wraps {@code PalettedContainer.count}, which 1.12.2
 * does not have. The identical work — counting a freshly loaded section's
 * blocks once — happens in {@code ExtendedBlockStorage.recalculateRefCounts},
 * called for every section of every chunk read from disk
 * ({@code AnvilChunkLoader} chunk loading) and on chunk unload bookkeeping.
 * Vanilla walks all 4,096 entries through the palette (a
 * {@code getBlockState} per entry) and tests each entry's block. Here the
 * entries are counted into an array indexed by palette id
 * ({@link PaletteCounting}) and each distinct id's state is resolved once:
 * the sums are the same, because a palette id always denotes the same state.
 * A null palette answer reads back as air in vanilla's {@code get}, and is
 * counted as air here too.
 *
 * <p>Storage wider than {@link PaletteCounting#MAX_BITS} bits (the registry
 * palette) and anything unexpected falls through to the original method.
 * The hook is a cancellable HEAD {@code @Inject} rather than upstream's
 * {@code @WrapMethod}: on this stack (Cleanroom's Mixin fork) a
 * {@code require = 0} wrap on this method silently never fired in the
 * live-run gate (no handler invocation across three server boots, while
 * the sibling {@code @Inject} resize hook fired on the first boot), so the
 * inject form — the same shape as the resize adaptation — is used.
 * Part of the chunkio group, so the plugin's CubicChunks / UniversalTweaks
 * stand-downs apply. Disable with
 * {@code -Dsuperchunk.chunkio.paletteCount=false} (upstream's switch name).
 */
@Mixin(ExtendedBlockStorage.class)
public abstract class ExtendedBlockStorageRecountMixin {

    @Unique
    private static final Logger SUPERCHUNK$LOGGER = LogManager.getLogger("SuperChunk");

    @Unique
    private static final boolean SUPERCHUNK$COUNT_ENABLED =
            Boolean.parseBoolean(System.getProperty("superchunk.chunkio.paletteCount", "true"));

    /**
     * {@code -Dsuperchunk.chunkio.paletteCount.verify=true}: each fast recount is checked
     * against the per-entry vanilla walk; a mismatch falls back to the original method.
     */
    @Unique
    private static final boolean SUPERCHUNK$VERIFY = Boolean.getBoolean("superchunk.chunkio.paletteCount.verify");
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$APPLIED = new java.util.concurrent.atomic.AtomicLong();
    @Unique
    private static final java.util.concurrent.atomic.AtomicLong SUPERCHUNK$BAD = new java.util.concurrent.atomic.AtomicLong();

    @Shadow
    private int blockRefCount;

    @Shadow
    private int tickRefCount;

    @Shadow
    private BlockStateContainer data;

    @Shadow
    public abstract IBlockState get(int x, int y, int z);

    @Inject(method = "recalculateRefCounts", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$recountByPaletteId(CallbackInfo ci) {
        if (SUPERCHUNK$COUNT_ENABLED && superchunk$tryRecount()) {
            ci.cancel();
        }
    }

    @Unique
    private boolean superchunk$tryRecount() {
        final BlockStateContainer container = this.data;
        if (!(container instanceof BlockStateContainerPaletteAccess)) {
            return false;
        }
        final BlockStateContainerPaletteAccess access = (BlockStateContainerPaletteAccess) container;
        final BitArray storage = access.superchunk$storage();
        final IBlockStatePalette palette = access.superchunk$palette();
        final int bits = access.superchunk$bits();
        if (storage == null || palette == null || bits < 1 || bits > PaletteCounting.MAX_BITS) {
            return false;
        }
        final Int2IntOpenHashMap counts = PaletteCounting.count(storage.getBackingLongArray(), bits, storage.size());
        int blocks = 0;
        int ticks = 0;
        for (Int2IntMap.Entry entry : counts.int2IntEntrySet()) {
            final IBlockState state = palette.getBlockState(entry.getIntKey());
            final Block block = state == null ? Blocks.AIR : state.getBlock();
            if (block != Blocks.AIR) {
                blocks += entry.getIntValue();
                if (block.getTickRandomly()) {
                    ticks += entry.getIntValue();
                }
            }
        }
        if (SUPERCHUNK$VERIFY && !superchunk$matchesVanilla(blocks, ticks)) {
            if (SUPERCHUNK$BAD.incrementAndGet() <= 10) {
                SUPERCHUNK$LOGGER.error("[palette-count] VERIFY MISMATCH: fast=({}, {}) — falling back to vanilla walk", blocks, ticks);
            }
            return false;
        }
        this.blockRefCount = blocks;
        this.tickRefCount = ticks;
        if (SUPERCHUNK$APPLIED.incrementAndGet() == 1L) {
            SUPERCHUNK$LOGGER.info("[palette-count] fast recount by palette id active (verify={})", SUPERCHUNK$VERIFY);
        }
        return true;
    }

    /** The vanilla per-entry walk, recomputed for verification only. */
    @Unique
    private boolean superchunk$matchesVanilla(int blocks, int ticks) {
        int vanillaBlocks = 0;
        int vanillaTicks = 0;
        for (int i = 0; i < 16; ++i) {
            for (int j = 0; j < 16; ++j) {
                for (int k = 0; k < 16; ++k) {
                    final Block block = this.get(i, j, k).getBlock();
                    if (block != Blocks.AIR) {
                        ++vanillaBlocks;
                        if (block.getTickRandomly()) {
                            ++vanillaTicks;
                        }
                    }
                }
            }
        }
        return vanillaBlocks == blocks && vanillaTicks == ticks;
    }
}
