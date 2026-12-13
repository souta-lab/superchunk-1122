package dev.superchunk.lithium.upstream.mixin.collections.entity_by_type;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.util.ClassInheritanceMultiMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

// 1.12.2 MCP: ClassInstanceMultiMap -> ClassInheritanceMultiMap、
// byClass フィールド -> map フィールド。
@Mixin(ClassInheritanceMultiMap.class)
public class ClassInstanceMultiMapMixin {

    @Mutable
    @Shadow
    @Final
    private Map<Class<?>, List<?>> map;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void init(Class<?> elementType, CallbackInfo ci) {
        this.map = new Reference2ReferenceOpenHashMap<>(this.map);
    }
}
