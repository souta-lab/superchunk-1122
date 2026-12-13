package dev.superchunk.lithium.tracking.entity;

import dev.superchunk.lithium.upstream.common.tracking.entity.MovementTrackerHelper;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;

import java.util.WeakHashMap;

/**
 * q-superchunk-port-0280: 1.12.2 seat for upstream Lithium's EntitySection
 * change times (SectionedEntityMovementTracker / LithiumData).
 *
 * <p>1.12.2 has no entity sections; the membership structure that already
 * partitions entities spatially is {@code Chunk.entityLists}, indexed by
 * (chunkX, Y slice 0-15, chunkZ). This log keeps, per world and per such
 * section, the last game time at which an entity of each movement-notifying
 * class (see {@link MovementTrackerHelper}) entered, left, or actually moved
 * within the section. A missing entry reads as time 0: every appearance of a
 * tracked entity passes through {@code Chunk#addEntity}, which bumps the
 * section, so "no entry" can only mean "nothing tracked ever happened here",
 * never "unknown".
 *
 * <p>Correctness direction: an {@code unchanged} answer that is wrong is a
 * bug (a hopper would skip a scan it needed); a {@code changed} answer that
 * is wrong costs only a vanilla-shaped scan. Every hook therefore bumps
 * conservatively (superset of real movement), never the reverse.
 *
 * <p>Entries for a chunk are dropped on chunk unload: while unloaded, no
 * reachable entity can be inside its sections, and a later reload re-enters
 * every entity through {@code Chunk#addEntity}, which bumps again.
 */
public final class EntityMovementChangeLog {

    private static final WeakHashMap<World, EntityMovementChangeLog> LOGS = new WeakHashMap<>();

    private static final int SLICES = 16;

    /** Per-chunk change times: [slice * classCount + classIndex]. */
    private final java.util.concurrent.ConcurrentHashMap<Long, long[]> chunkTimes = new java.util.concurrent.ConcurrentHashMap<>();

    private EntityMovementChangeLog() {
    }

    private static int classCount() {
        return Math.max(1, MovementTrackerHelper.NUM_MOVEMENT_NOTIFYING_CLASSES);
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFF_FFFFL);
    }

    public static synchronized EntityMovementChangeLog get(World world) {
        EntityMovementChangeLog log = LOGS.get(world);
        if (log == null) {
            log = new EntityMovementChangeLog();
            LOGS.put(world, log);
        }
        return log;
    }

    /**
     * Records movement/membership of {@code entity} in the section it is
     * currently registered in (entity.chunkCoordX/Y/Z). No-op for entities
     * whose class notifies nobody.
     */
    public static void recordMovement(World world, Entity entity) {
        int mask = MovementTrackerHelper.getNotificationMask(entity);
        if (mask == 0) {
            return;
        }
        recordMovementAt(world, entity.chunkCoordX, entity.chunkCoordY, entity.chunkCoordZ,
                mask, world.getTotalWorldTime());
    }

    /** Records a bump for an explicit section (teleport pre-move seat, tests). */
    public static void recordMovementAt(World world, int chunkX, int sliceY, int chunkZ, int mask, long time) {
        if (mask == 0 || sliceY < 0 || sliceY >= SLICES) {
            return;
        }
        EntityMovementChangeLog log = get(world);
        long[] times = log.chunkTimes.computeIfAbsent(chunkKey(chunkX, chunkZ), k -> new long[SLICES * classCount()]);
        int classes = classCount();
        synchronized (times) {
            for (int i = 0; i < classes; i++) {
                if ((mask & (1 << i)) != 0) {
                    int idx = sliceY * classes + i;
                    if (time > times[idx]) {
                        times[idx] = time;
                    }
                }
            }
        }
        EntityMovementTrackers.onMovement(world, chunkX, sliceY, chunkZ, mask, time);
    }

    /** Max change time of {@code classIndex} over the inclusive section range; missing sections read 0. */
    public static long maxChangeTime(World world, int classIndex,
                                     int chunkX1, int sliceY1, int chunkZ1,
                                     int chunkX2, int sliceY2, int chunkZ2) {
        EntityMovementChangeLog log;
        synchronized (EntityMovementChangeLog.class) {
            log = LOGS.get(world);
        }
        if (log == null || classIndex < 0) {
            return 0L;
        }
        int classes = classCount();
        if (classIndex >= classes) {
            return 0L;
        }
        long max = 0L;
        for (int cx = chunkX1; cx <= chunkX2; cx++) {
            for (int cz = chunkZ1; cz <= chunkZ2; cz++) {
                long[] times = log.chunkTimes.get(chunkKey(cx, cz));
                if (times == null) {
                    continue;
                }
                synchronized (times) {
                    for (int sy = sliceY1; sy <= sliceY2; sy++) {
                        long t = times[sy * classes + classIndex];
                        if (t > max) {
                            max = t;
                        }
                    }
                }
            }
        }
        return max;
    }

    /** Drops all section times of a chunk (chunk unload seat). */
    public static void dropChunk(World world, int chunkX, int chunkZ) {
        EntityMovementChangeLog log;
        synchronized (EntityMovementChangeLog.class) {
            log = LOGS.get(world);
        }
        if (log != null) {
            log.chunkTimes.remove(chunkKey(chunkX, chunkZ));
        }
    }
}
