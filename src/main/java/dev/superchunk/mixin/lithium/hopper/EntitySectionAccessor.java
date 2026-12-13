// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// NO 1.12.2 EQUIVALENT: EntitySection does not exist in 1.12.2 (chunk entity storage is Chunk#entityLists, no section accessor).
package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.util.ClassInheritanceMultiMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 1.21: @Accessor("storage") ClassInstanceMultiMap<T> getCollection() on EntitySection.
 * 1.12.2 has no EntitySection (Chunk#entityLists / ClassInheritanceMultiMap per entity class
 * is the closest storage, at Chunk level, not a section object). NO EQUIVALENT; original kept:
 */
// original (1.21):
// @Mixin(EntitySection.class)
// public interface EntitySectionAccessor<T> {
//     @Accessor("storage") ClassInstanceMultiMap<T> getCollection();
// }
@Mixin(ClassInheritanceMultiMap.class)
public interface EntitySectionAccessor<T> {
    // TODO(verify): no "storage" field target in 1.12.2; see Chunk#entityLists.
}
