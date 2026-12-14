package dev.superchunk.mixin.server;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityTracker;
import net.minecraft.entity.EntityTrackerEntry;
import net.minecraft.util.IntHashMap;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prevents {@link java.util.ConcurrentModificationException} in
 * {@link EntityTracker#tick()} when parallel worldgen populate workers spawn
 * animals via {@code WorldEntitySpawner.performWorldGenSpawning} while the
 * server thread is already ticking tracked entities.
 */
@Mixin(EntityTracker.class)
public abstract class EntityTrackerSyncMixin {

    @Mutable
    @Shadow
    @Final
    private Set<EntityTrackerEntry> entries;

    @Shadow
    @Final
    private IntHashMap<EntityTrackerEntry> trackedEntityHashTable;

    @Inject(method = "<init>(Lnet/minecraft/world/WorldServer;)V", at = @At("RETURN"))
    private void superchunk$concurrentEntries(WorldServer worldIn, CallbackInfo ci) {
        Set<EntityTrackerEntry> concurrent = ConcurrentHashMap.newKeySet();
        if (this.entries != null) {
            concurrent.addAll(this.entries);
        }
        this.entries = concurrent;
    }
}
