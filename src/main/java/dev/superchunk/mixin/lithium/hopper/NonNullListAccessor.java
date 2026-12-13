// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.util.NonNullList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** 1.12.2 mapping: net.minecraft.core.NonNullList -> net.minecraft.util.NonNullList, field "list" -> "delegate". */
@Mixin(NonNullList.class)
public interface NonNullListAccessor<T> {
    @Accessor("delegate")
    List<T> getDelegate();
}
