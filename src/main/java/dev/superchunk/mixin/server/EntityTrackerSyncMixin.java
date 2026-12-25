package dev.superchunk.mixin.server;

import dev.superchunk.server.SynchronizedIntHashMap;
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
 *
 * <p>Priority contract (q-superchunk-port-0526 / q-superchunk-port-0530):
 * StellarCore 1.6.11's {@code MixinEntityTracker} injects into the same
 * {@code EntityTracker.<init>(WorldServer)} {@code @At("RETURN")} point at the
 * default priority 1000 and unconditionally replaces {@code entries} with a
 * non-thread-safe fastutil {@code ObjectOpenHashSet}. Mixin applies handlers
 * in ascending priority order, so this mixin runs at priority 2000 to execute
 * strictly after StellarCore and re-establish the concurrent set (carrying
 * over whatever elements the earlier handler installed).
 *
 * <p>The {@code trackedEntityHashTable} is replaced in the same handler with
 * a {@link SynchronizedIntHashMap}: vanilla {@code IntHashMap} is not
 * thread-safe, and {@code track()} / {@code untrack()} reach it from
 * ChunkSystem populate workers concurrently with the server thread.
 */
@Mixin(value = EntityTracker.class, priority = 2000)
public abstract class EntityTrackerSyncMixin {

    @Mutable
    @Shadow
    @Final
    private Set<EntityTrackerEntry> entries;

    @Mutable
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

        // The hash table is empty at construction time, so a plain swap is
        // lossless; the synchronized subclass protects every later access
        // path, including vanilla-internal lookups.
        this.trackedEntityHashTable = new SynchronizedIntHashMap<EntityTrackerEntry>();
    }
}
