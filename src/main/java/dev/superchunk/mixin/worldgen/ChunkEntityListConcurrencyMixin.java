package dev.superchunk.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.superchunk.worldgen.EntityListConcurrency;
import net.minecraft.entity.Entity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * CME guard for {@code Chunk.entityLists} (q-superchunk-port-0306; seat and
 * design in {@link EntityListConcurrency}).
 *
 * <ul>
 *   <li>Every Chunk constructor RETURN installs concurrent (copy-on-write)
 *       internals into the 16 section maps, so server-thread iteration in
 *       {@code getEntitiesOfTypeWithinAABB} /
 *       {@code getEntitiesWithinAABBForEntity} is snapshot-based and can
 *       never throw {@code ConcurrentModificationException}.</li>
 *   <li>{@code addEntity} / {@code removeEntityAtIndex} run their
 *       section-map mutation under that section's monitor, serialising
 *       populate workers against each other, and promote any lazily created
 *       per-class list to copy-on-write inside the same lock.</li>
 * </ul>
 *
 * MCP names in the RFG dev environment, SRG names in the Cleanroom
 * production environment (dual-name pattern, {@code remap = false},
 * {@code require = 0} degrade-to-vanilla contract):
 * {@code addEntity} = {@code func_76612_a},
 * {@code removeEntityAtIndex} = {@code func_76608_a};
 * {@code ClassInheritanceMultiMap.add}/{@code remove} keep their names in
 * both environments (verified against the joined SRG sources).
 */
@Mixin(Chunk.class)
public abstract class ChunkEntityListConcurrencyMixin {

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void superchunk$installConcurrentEntityLists(CallbackInfo ci) {
        EntityListConcurrency.install((Chunk) (Object) this);
    }

    @WrapOperation(method = {"addEntity(Lnet/minecraft/entity/Entity;)V",
            "func_76612_a(Lnet/minecraft/entity/Entity;)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/ClassInheritanceMultiMap;add(Ljava/lang/Object;)Z"),
            remap = false, require = 0)
    private boolean superchunk$syncAddMcp(ClassInheritanceMultiMap<Entity> map, Entity entity,
                                          Operation<Boolean> original) {
        return superchunk$syncAdd(map, entity, original);
    }

    @WrapOperation(method = {"removeEntityAtIndex(Lnet/minecraft/entity/Entity;I)V",
            "func_76608_a(Lnet/minecraft/entity/Entity;I)V"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/ClassInheritanceMultiMap;remove(Ljava/lang/Object;)Z"),
            remap = false, require = 0)
    private boolean superchunk$syncRemoveMcp(ClassInheritanceMultiMap<Entity> map, Entity entity,
                                             Operation<Boolean> original) {
        synchronized (map) {
            return original.call(map, entity);
        }
    }

    private boolean superchunk$syncAdd(ClassInheritanceMultiMap<Entity> map, Entity entity,
                                       Operation<Boolean> original) {
        synchronized (map) {
            boolean added = original.call(map, entity);
            if (added) {
                EntityListConcurrency.fixupAfterAdd(map);
            }
            return added;
        }
    }
}
