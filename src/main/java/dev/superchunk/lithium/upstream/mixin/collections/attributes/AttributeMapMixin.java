package dev.superchunk.lithium.upstream.mixin.collections.attributes;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.entity.ai.attributes.AttributeMap;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

// 1.12.2 MCP: AttributeInstance -> IAttributeInstance。1.21 の
// attributesToUpdate / attributesToSync の2セットは 1.12.2 にはなく、
// 相当する更新追跡セットは dirtyInstances の1つだけである。
@Mixin(AttributeMap.class)
public class AttributeMapMixin {

    @Mutable
    @Shadow
    @Final
    private Set<IAttributeInstance> dirtyInstances;

    @Inject(
            method = "<init>",
            at = @At("RETURN")
    )
    private void initCollections(CallbackInfo ci) {
        this.dirtyInstances = new ReferenceOpenHashSet<>(0);
    }
}
