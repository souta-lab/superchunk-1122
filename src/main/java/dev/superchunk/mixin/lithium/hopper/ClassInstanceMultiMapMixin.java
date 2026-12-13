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
