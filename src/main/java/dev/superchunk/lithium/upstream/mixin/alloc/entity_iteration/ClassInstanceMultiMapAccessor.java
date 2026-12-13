package dev.superchunk.lithium.upstream.mixin.alloc.entity_iteration;

import net.minecraft.util.ClassInheritanceMultiMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(ClassInheritanceMultiMap.class)
public interface ClassInstanceMultiMapAccessor<T> {

    // 1.12.2 MCP: ClassInheritanceMultiMap の全要素リストは values フィールド。
    @Accessor("values")
    List<T> getAllInstances();

}
