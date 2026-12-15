package dev.superchunk.worldgen;

import net.minecraft.entity.Entity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Makes a {@link Chunk}'s {@code entityLists} safe for the ChunkSystem
 * threading model (q-superchunk-port-0306).
 *
 * <p>Seat: with async POPULATED, populate workers call
 * {@code Chunk.addEntity} (decoration/structure entity spawns) while the
 * server thread iterates the same section lists in
 * {@code Chunk.getEntitiesOfTypeWithinAABB} (entity tick collision scans).
 * Vanilla's {@link ClassInheritanceMultiMap} backs every list with a plain
 * {@link ArrayList} inside a plain {@code HashMap}, so that pair produced a
 * live {@code ConcurrentModificationException} (PC bench
 * {@code bench_superchunk-gpu_r3.log}, 2026-12-15).
 *
 * <p>Fix: at Chunk construction, swap each section map's internals for
 * concurrent equivalents — the {@code values} list and every per-class list
 * become {@link CopyOnWriteArrayList} (iteration is a snapshot, never CME;
 * adds are thread-safe), the class map becomes a {@link ConcurrentHashMap}
 * and the known-keys set a concurrent set. Section entity counts are small
 * and adds are rare next to tick iteration, so copy-on-write costs are the
 * right trade. Per-class lists created lazily afterwards by
 * {@code addForClass} still start as plain ArrayLists; the Chunk mixin
 * serialises {@code addEntity}/{@code removeEntityAtIndex} per section and
 * runs {@link #fixupAfterAdd} inside that lock so a fresh per-class list is
 * promoted to copy-on-write before any later add can race an iteration.
 *
 * <p>Field access is by reflection over MCP-or-SRG names (dev / Cleanroom
 * production), following the repo's dual-name pattern. Any failure degrades
 * to vanilla behaviour and is logged once.
 */
public final class EntityListConcurrency {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-EntityLists");

    private static final Field CHUNK_LISTS = findField(Chunk.class, "entityLists", "field_76645_j");
    private static final Field MAP_MAP = findField(ClassInheritanceMultiMap.class, "map", "field_180218_a");
    private static final Field MAP_KEYS = findField(ClassInheritanceMultiMap.class, "knownKeys", "field_180216_b");
    private static final Field MAP_VALUES = findField(ClassInheritanceMultiMap.class, "values", "field_181745_e");
    private static final boolean AVAILABLE = CHUNK_LISTS != null && MAP_MAP != null && MAP_KEYS != null && MAP_VALUES != null;
    private static boolean loggedFailure;

    private EntityListConcurrency() {
    }

    private static Field findField(Class<?> owner, String mcp, String srg) {
        try {
            Field f = owner.getDeclaredField(mcp);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ignored) {
            try {
                Field f = owner.getDeclaredField(srg);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                return null;
            }
        }
    }

    /** Rebuilds every section map of {@code chunk} with concurrent internals. Called from Chunk {@code <init>}. */
    public static void install(Chunk chunk) {
        if (!AVAILABLE) {
            logFailureOnce("entityLists field layout not found; CME guard inactive");
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            ClassInheritanceMultiMap<Entity>[] lists =
                    (ClassInheritanceMultiMap<Entity>[]) CHUNK_LISTS.get(chunk);
            if (lists == null) {
                return;
            }
            for (ClassInheritanceMultiMap<Entity> section : lists) {
                if (section != null) {
                    makeThreadSafe(section);
                }
            }
        } catch (Throwable t) {
            logFailureOnce("failed to install concurrent entityLists: " + t);
        }
    }

    @SuppressWarnings("unchecked")
    private static void makeThreadSafe(ClassInheritanceMultiMap<Entity> section) throws IllegalAccessException {
        synchronized (section) {
            List<Entity> oldValues = (List<Entity>) MAP_VALUES.get(section);
            CopyOnWriteArrayList<Entity> values = new CopyOnWriteArrayList<>(oldValues);
            Map<Class<?>, List<Entity>> oldMap = (Map<Class<?>, List<Entity>>) MAP_MAP.get(section);
            Map<Class<?>, List<Entity>> newMap = new ConcurrentHashMap<>();
            for (Map.Entry<Class<?>, List<Entity>> e : oldMap.entrySet()) {
                // The base-class entry IS the values list in vanilla; keep that identity.
                newMap.put(e.getKey(), e.getValue() == oldValues
                        ? values
                        : new CopyOnWriteArrayList<>(e.getValue()));
            }
            Set<Class<?>> oldKeys = (Set<Class<?>>) MAP_KEYS.get(section);
            Set<Class<?>> newKeys = Collections.newSetFromMap(new ConcurrentHashMap<>());
            newKeys.addAll(oldKeys);
            MAP_VALUES.set(section, values);
            MAP_MAP.set(section, newMap);
            MAP_KEYS.set(section, newKeys);
        }
    }

    /**
     * Promotes any per-class list that {@code addForClass} created as a plain
     * ArrayList during the add that just completed. Caller must hold the
     * section monitor (the Chunk mixin does), so promotion cannot race
     * another add on this section.
     */
    @SuppressWarnings("unchecked")
    public static void fixupAfterAdd(ClassInheritanceMultiMap<Entity> section) {
        if (!AVAILABLE) {
            return;
        }
        try {
            Map<Class<?>, List<Entity>> map = (Map<Class<?>, List<Entity>>) MAP_MAP.get(section);
            if (map == null) {
                return;
            }
            for (Map.Entry<Class<?>, List<Entity>> e : map.entrySet()) {
                List<Entity> list = e.getValue();
                if (list != null && !(list instanceof CopyOnWriteArrayList)) {
                    e.setValue(new CopyOnWriteArrayList<>(list));
                }
            }
        } catch (Throwable t) {
            logFailureOnce("entityLists fixup failed: " + t);
        }
    }

    private static void logFailureOnce(String msg) {
        if (!loggedFailure) {
            loggedFailure = true;
            LOGGER.warn("EntityListConcurrency: {}", msg);
        }
    }
}
