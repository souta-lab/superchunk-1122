// DETACHED (2026-12-13, firing audit): unregistered from mixins.superchunk.json.
// The redirect targets method "find" on ClassInheritanceMultiMap; 1.12.2's
// ClassInheritanceMultiMap has no find(Class) method at all (its lookup API is
// getByClass(Class), served from a precomputed per-class map), so with
// require = 0 / expect = 0 the redirect was silently inert from the day it was
// transcribed. The upstream seat (Lithium's find loop over the full list) has
// no 1.12.2 counterpart to re-target. Re-register only against a verified
// 1.12.2 call site.
// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.hopper;

import net.minecraft.util.ClassInheritanceMultiMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 1.12.2 mapping: ClassInstanceMultiMap -> ClassInheritanceMultiMap.
 * TODO(verify): 1.12.2 ClassInheritanceMultiMap#find(Class) loop shape / isAssignableFrom call site.
 */
@Mixin(value = ClassInheritanceMultiMap.class, priority = 1010)
public class ClassInstanceMultiMapMixin<T> {
    //require = 0 due to the overwrite in the other TypeFilterableListMixin
    @Redirect(method = "find", at = @At(value = "INVOKE", target = "Ljava/lang/Class;isAssignableFrom(Ljava/lang/Class;)Z", remap = false), require = 0, expect = 0)
    private boolean superchunk$isAlwaysAssignable(Class<?> aClass, Class<?> cls) {
        return true;
    }
}
