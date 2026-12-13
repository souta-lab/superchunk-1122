package dev.superchunk.lithium.tracking.entity;

import dev.superchunk.lithium.upstream.common.tracking.entity.MovementTrackerHelper;
import dev.superchunk.lithium.upstream.common.tracking.entity.SectionedEntityMovementListener;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * q-superchunk-port-0280: 1.12.2 adaptation of upstream Lithium's
 * SectionedEntityMovementTracker. Upstream binds a tracker to a
 * WorldSectionBox of EntitySections; 1.12.2 has no entity sections, so the
 * range is expressed in the seats that do exist: chunk coordinates and the
 * Y slices of {@code Chunk.entityLists}. The range is grown by 2 blocks on
 * every side exactly like vanilla's own entity queries
 * ({@code World#getEntitiesWithinAABB}), so a tracker never misses an
 * entity vanilla would have seen.
 *
 * <p>{@link #isUnchangedSince(long)} is the hopper fast path's soundness
 * core: it may only answer {@code true} when no entity of the tracked class
 * entered, left, or moved inside the range after the given time. Movement
 * detection is deliberately conservative (see
 * {@link EntityMovementChangeLog}); a false "changed" costs one
 * vanilla-shaped scan, a false "unchanged" would lose items.
 *
 * <p>Instances are canonicalized per (world, tracker type, class, range)
 * by {@link EntityMovementTrackers}; use the subclasses' {@code registerAt}.
 */
public abstract class SectionedEntityMovementTracker<S> {

    protected final World world;
    protected final AxisAlignedBB box;
    protected final Class<S> clazz;

    /** Inclusive section range. */
    protected final int chunkX1, sliceY1, chunkZ1, chunkX2, sliceY2, chunkZ2;

    /** Index into MovementTrackerHelper's class list, or -1 when untracked. */
    protected final int trackedClassIndex;

    private final long registrationTime;
    private long lastMovementTime;
    private int timesRegistered;
    private final ReferenceOpenHashSet<SectionedEntityMovementListener> oneShotListeners = new ReferenceOpenHashSet<>();

    protected SectionedEntityMovementTracker(World world, AxisAlignedBB box, Class<S> clazz) {
        this.world = world;
        this.box = box;
        this.clazz = clazz;
        this.chunkX1 = MathHelper.floor((box.minX - 2.0D) / 16.0D);
        this.chunkX2 = MathHelper.floor((box.maxX + 2.0D) / 16.0D);
        this.chunkZ1 = MathHelper.floor((box.minZ - 2.0D) / 16.0D);
        this.chunkZ2 = MathHelper.floor((box.maxZ + 2.0D) / 16.0D);
        this.sliceY1 = MathHelper.clamp(MathHelper.floor((box.minY - 2.0D) / 16.0D), 0, 15);
        this.sliceY2 = MathHelper.clamp(MathHelper.floor((box.maxY + 2.0D) / 16.0D), 0, 15);
        this.trackedClassIndex = MovementTrackerHelper.MOVEMENT_NOTIFYING_ENTITY_CLASSES.indexOf(clazz);
        this.registrationTime = world.getTotalWorldTime();
        this.lastMovementTime = this.registrationTime;
    }

    public final void register() {
        this.timesRegistered++;
    }

    public final void unRegister() {
        if (--this.timesRegistered > 0) {
            return;
        }
        this.timesRegistered = 0;
        EntityMovementTrackers.disarm(this);
        this.oneShotListeners.clear();
        EntityMovementTrackers.removeCanonical(this);
    }

    /**
     * Upstream semantics: {@code true} iff nothing of the tracked class
     * changed in range after {@code lastCheckedTime}. Registration itself
     * counts as a change (upstream's register() calls setChanged), so a
     * first check against a pre-registration timestamp always scans.
     */
    public boolean isUnchangedSince(long lastCheckedTime) {
        if (this.trackedClassIndex < 0) {
            return false;
        }
        long sectionMax = EntityMovementChangeLog.maxChangeTime(this.world, this.trackedClassIndex,
                this.chunkX1, this.sliceY1, this.chunkZ1, this.chunkX2, this.sliceY2, this.chunkZ2);
        long max = Math.max(sectionMax, this.lastMovementTime);
        return lastCheckedTime > max;
    }

    /** Registers a one-shot listener, woken by the next in-range movement of the tracked class. */
    public void listenToEntityMovementOnce(SectionedEntityMovementListener listener) {
        boolean wasEmpty;
        synchronized (this.oneShotListeners) {
            wasEmpty = this.oneShotListeners.isEmpty();
            this.oneShotListeners.add(listener);
        }
        if (wasEmpty) {
            EntityMovementTrackers.arm(this);
        }
    }

    boolean acceptsSection(int chunkX, int sliceY, int chunkZ, int mask) {
        return this.trackedClassIndex >= 0
                && (mask & (1 << this.trackedClassIndex)) != 0
                && chunkX >= this.chunkX1 && chunkX <= this.chunkX2
                && chunkZ >= this.chunkZ1 && chunkZ <= this.chunkZ2
                && sliceY >= this.sliceY1 && sliceY <= this.sliceY2;
    }

    void handleMovement(long time) {
        if (time > this.lastMovementTime) {
            this.lastMovementTime = time;
        }
        List<SectionedEntityMovementListener> toFire;
        synchronized (this.oneShotListeners) {
            if (this.oneShotListeners.isEmpty()) {
                return;
            }
            toFire = new ArrayList<>(this.oneShotListeners);
            this.oneShotListeners.clear();
        }
        EntityMovementTrackers.disarm(this);
        for (SectionedEntityMovementListener listener : toFire) {
            listener.lithium$handleEntityMovement(this.clazz);
        }
    }

    /**
     * Entities of the tracked class currently inside {@link #box}, gathered
     * from the section lists in vanilla query order (chunk X, chunk Z,
     * slice). The section lists are iterated directly instead of via
     * {@code ClassInheritanceMultiMap#getByClass}: that lookup rejects
     * interface classes (IInventory is not an Entity subclass), while the
     * inventory tracker needs exactly those.
     */
    public List<S> getEntities() {
        ArrayList<S> result = new ArrayList<>();
        for (int cx = this.chunkX1; cx <= this.chunkX2; cx++) {
            for (int cz = this.chunkZ1; cz <= this.chunkZ2; cz++) {
                Chunk chunk = this.world.getChunkProvider().getLoadedChunk(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (int sy = this.sliceY1; sy <= this.sliceY2; sy++) {
                    for (Entity entity : chunk.getEntityLists()[sy]) {
                        S converted = this.convert(entity);
                        if (converted != null && entity.getEntityBoundingBox().intersects(this.box)) {
                            result.add(converted);
                        }
                    }
                }
            }
        }
        return result;
    }

    /** Converts a section-list entity to the tracked type, or null to skip it. */
    @Nullable
    protected abstract S convert(Entity entity);

    // Canonical-key accessors (EntityMovementTrackers).
    final World world() {
        return this.world;
    }

    final Class<S> trackedClass() {
        return this.clazz;
    }

    final int[] rangeKey() {
        return new int[]{this.chunkX1, this.sliceY1, this.chunkZ1, this.chunkX2, this.sliceY2, this.chunkZ2};
    }
}
