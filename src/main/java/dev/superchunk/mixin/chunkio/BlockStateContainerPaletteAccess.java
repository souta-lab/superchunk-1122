package dev.superchunk.mixin.chunkio;

import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * q-superchunk-port-0271: exposes {@code BlockStateContainer}'s palette
 * internals to {@link ExtendedBlockStorageRecountMixin}.
 *
 * <p>1122-ADAPT: upstream ships two accessor interfaces against 1.21's
 * {@code PalettedContainer} — {@code IPalettedContainerStrategyAccess}
 * (for {@code Strategy.calculateBitsForSerialization}) and
 * {@code IPalettedContainerUnpackAccess} (for the static
 * {@code PalettedContainer.unpack}). Neither target exists in 1.12.2:
 * {@code BlockStateContainer} has no Strategy type (its bit width is chosen by
 * the fixed thresholds in {@code setBits}) and no pack/unpack pair (chunk save
 * and load go through {@code getDataForNBT} / {@code setDataFromNBT} and the
 * network {@code read}/{@code write}). Those two interfaces are therefore not
 * ported; what the 1.12.2 count adaptation needs is plain field access to the
 * container's storage, palette and bit width, which is what this interface
 * provides.
 */
@Mixin(BlockStateContainer.class)
public interface BlockStateContainerPaletteAccess {

    @Accessor("storage")
    BitArray superchunk$storage();

    @Accessor("palette")
    IBlockStatePalette superchunk$palette();

    @Accessor("bits")
    int superchunk$bits();
}
