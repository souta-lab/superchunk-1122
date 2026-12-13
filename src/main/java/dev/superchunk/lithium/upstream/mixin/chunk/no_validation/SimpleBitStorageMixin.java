package dev.superchunk.lithium.upstream.mixin.chunk.no_validation;

import net.minecraft.util.BitArray;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 1.12.2 adaptation of the 1.21 {@code SimpleBitStorage} no-validation
 * patch: 1.12.2 has no {@code SimpleBitStorage}/{@code ZeroBitStorage};
 * the packed block storage inside
 * {@code net.minecraft.world.chunk.BlockStateContainer} (held by
 * {@code ExtendedBlockStorage}) is {@link BitArray}, whose
 * {@code getAt}/{@code setAt} make the same
 * {@code org.apache.commons.lang3.Validate#inclusiveBetween} bounds
 * checks. Redirect them away exactly as upstream did. 1.12.2
 * {@code BitArray} has no {@code getAndSet}, so the redirected methods
 * are {@code getAt(I)I} and {@code setAt(II)V} only.
 */
@Mixin(BitArray.class)
public class SimpleBitStorageMixin {
    @Redirect(
            method = {"getAt(I)I", "setAt(II)V"},
            at = @At(value = "INVOKE", target = "Lorg/apache/commons/lang3/Validate;inclusiveBetween(JJJ)V", remap = false)
    )
    public void skipValidation(long start, long end, long value) {
    }
}
