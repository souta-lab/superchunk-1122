package dev.superchunk.mixin.server;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fixes duplicate entity ids when parallel ChunkSystem populate workers
 * construct entities concurrently (q-superchunk-port-0324).
 *
 * <p>Vanilla {@code Entity.<init>} assigns {@code entityId} from the static
 * {@code nextEntityID} counter with a non-atomic read-modify-write
 * (verified in bytecode: {@code getstatic / dup / iadd / putstatic}).
 * Two workers can therefore receive the same id, and the second
 * {@code EntityTracker.track} then throws
 * {@code IllegalStateException: Entity is already tracked!} because
 * {@code trackedEntityHashTable} already contains that id
 * (seed_2, 2026-12-16 bench, SuperChunk-ChunkSystem-3).
 *
 * <p>This mixin reassigns {@code entityId} at the end of the constructor
 * from a process-wide {@link AtomicInteger} that advances exactly once per
 * construction, mirroring the vanilla counter's cardinality. Explicit
 * {@code setEntityId} calls afterwards (e.g. NBT load restoring a saved id)
 * still win, exactly as in vanilla.
 */
@Mixin(Entity.class)
public abstract class EntityIdAtomicMixin {

    @Unique
    private static final AtomicInteger SUPERCHUNK_ENTITY_ID_COUNTER = new AtomicInteger();

    @Mutable
    @Shadow
    private int entityId;

    @Inject(method = "<init>(Lnet/minecraft/world/World;)V", at = @At("RETURN"))
    private void superchunk$atomicEntityId(World worldIn, CallbackInfo ci) {
        this.entityId = SUPERCHUNK_ENTITY_ID_COUNTER.getAndIncrement();
    }
}
