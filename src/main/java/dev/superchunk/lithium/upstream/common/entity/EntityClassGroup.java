// DETACHED (q-superchunk-port-0263): the class-group mechanism is built on the 1.21 EntityType<T> registry and on entity classes that do not exist in 1.12.2 (wind charges, Interaction). Its only consumer chain (ClassInstanceMultiMapMixin) is already DETACHED for the same reason (see that file). A 1.12.2 form needs a from-scratch design on ClassInheritanceMultiMap; ClassGroupFilterableList keeps referencing this type so the interface still compiles.
// The transcribed original is preserved in this branch's git history (transcription
// commit 101c1eb); this shell keeps the type present so references compile.
package dev.superchunk.lithium.upstream.common.entity;

public class EntityClassGroup {
}
