package dev.superchunk.lithium.upstream.mixin.collections.goals;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.profiler.Profiler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

// 1.12.2 MCP: GoalSelector -> EntityAITasks、WrappedGoal のコレクションは
// Set<EntityAITasks.EntityAITaskEntry> の taskEntries フィールド。
// ProfilerFiller の Supplier ではなく Profiler を直接受ける。
@Mixin(EntityAITasks.class)
public abstract class GoalSelectorMixin {

    @Mutable
    @Shadow
    @Final
    private Set<EntityAITasks.EntityAITaskEntry> taskEntries;

    /**
     * Replace the goal set with an optimized collection type which performs better for iteration.
     */
    @Inject(method = "<init>(Lnet/minecraft/profiler/Profiler;)V", at = @At("RETURN"))
    private void reinit(Profiler profiler, CallbackInfo ci) {
        this.taskEntries = new ObjectLinkedOpenHashSet<>(this.taskEntries);
    }
}
