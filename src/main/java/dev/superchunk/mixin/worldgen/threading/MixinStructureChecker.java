/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStructureChecker.java
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.StructureSpatialIndex;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;


/**
 * 1.12.2 adaptation: 1.21 has no direct equivalent target - StructureCheck's
 * loadedChunks/featureChecks maps do not exist in 1.12.2; stronghold/structure lookup
 * state lives in MapGenStructure.structureMap (chunk-coords -> structure name) plus the
 * per-generator start caches. The upstream mechanism (synchronize the shared lookup
 * maps at construction) is applied to structureMap, the one such shared mutable map
 * MapGenStructure owns. The upstream storeFullResults forEach-locking has no 1.12.2
 * counterpart (no such method/map pair) and is dropped.
 *
 * <p>Populate candidate 2 (q-superchunk-port-0318): {@code generateStructure}
 * is overwritten with a spatially indexed, monitor-shrunk version. Vanilla
 * holds the per-generator monitor for a full {@code structureMap} scan plus
 * all structure block placement. Here the candidate set comes from a
 * {@link StructureSpatialIndex} (exact: a start intersecting the chunk must
 * overlap the chunk's index cell):
 * <ul>
 *   <li>0 intersecting candidates: return without touching the monitor.</li>
 *   <li>1 candidate: placement runs under that start's own monitor only, so
 *       different starts proceed in parallel and the generator monitor is
 *       never held. {@code isValidForPostProcess} is re-checked inside the
 *       per-start monitor (its only stateful implementation, the ocean
 *       monument's processed set, is mutated by {@code notifyPostProcessAt}
 *       under the same per-start monitor).</li>
 *   <li>2+ candidates: exact vanilla semantics, including iteration order
 *       (which drives the shared Random consumption), under the generator
 *       monitor - the rare multi-structure overlap keeps bit-exact order.</li>
 * </ul>
 * Bounding boxes are stable once a start is put into {@code structureMap}
 * (they are computed in the start's constructor / NBT load before the put,
 * and placement only removes components, never expands the box), so indexing
 * at first sight is sound. Starts with a null box fall back to an
 * always-scanned list, as vanilla visits them on every call.
 */
@Mixin(MapGenStructure.class)
public abstract class MixinStructureChecker {

    // Raw type: the 1.12.2 key/value types (chunk-pos key) are verified at integration;
    // only the synchronization mechanism is transcribed here.
    @Mutable
    @Shadow protected Long2ObjectMap<StructureStart> structureMap;

    @Shadow protected abstract void initializeStructureData(World worldIn);

    @Shadow private net.minecraft.world.gen.structure.MapGenStructureData structureData;

    /** Vanilla {@code setStructureStart} verbatim (it is private, so it is replicated, not shadowed). */
    @Unique
    private void superchunk$setStructureStart(int chunkX, int chunkZ, StructureStart start) {
        this.structureData.writeInstance(start.writeStructureComponentsToNBT(chunkX, chunkZ), chunkX, chunkZ);
        this.structureData.markDirty();
    }

    @Unique
    private final StructureSpatialIndex<StructureStart> superchunk$spatialIndex = new StructureSpatialIndex<>();

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        this.structureMap = Long2ObjectMaps.synchronize(this.structureMap);
    }

    @Unique
    private void superchunk$syncIndex() {
        if (this.superchunk$spatialIndex.indexedCount() == this.structureMap.size()) {
            return;
        }
        // structureMap is a synchronized wrapper; iteration needs its monitor.
        synchronized (this.structureMap) {
            ObjectIterator<StructureStart> it = this.structureMap.values().iterator();
            while (it.hasNext()) {
                StructureStart start = it.next();
                if (this.superchunk$spatialIndex.isIndexed(start)) {
                    continue;
                }
                StructureBoundingBox box = start.getBoundingBox();
                if (box == null) {
                    this.superchunk$spatialIndex.addNoBoxIfAbsent(start);
                } else {
                    this.superchunk$spatialIndex.addIfAbsent(start, box.minX, box.minZ, box.maxX, box.maxZ);
                }
            }
        }
    }

    /**
     * @author SuperChunk
     * @reason spatial index + per-start monitor instead of a monitored full scan (q-superchunk-port-0318)
     */
    @Overwrite
    public boolean generateStructure(World worldIn, Random randomIn, ChunkPos chunkCoord) {
        this.initializeStructureData(worldIn);
        this.superchunk$syncIndex();
        int i = (chunkCoord.x << 4) + 8;
        int j = (chunkCoord.z << 4) + 8;

        List<StructureStart> candidates = this.superchunk$spatialIndex.candidatesForChunk(chunkCoord.x, chunkCoord.z);
        List<StructureStart> hits = null;
        for (StructureStart start : candidates) {
            if (start.isSizeableStructure() && start.isValidForPostProcess(chunkCoord)
                    && start.getBoundingBox() != null
                    && start.getBoundingBox().intersectsWith(i, j, i + 15, j + 15)) {
                if (hits == null) {
                    hits = new ArrayList<>(2);
                }
                hits.add(start);
            }
        }
        // Null-box candidates cannot be intersection-tested here; vanilla
        // would NPE on a sizeable one, and a non-sizeable one never hits.
        if (hits == null) {
            StructureSpatialIndex.STAT_EMPTY.incrementAndGet();
            return false;
        }
        if (hits.size() == 1) {
            StructureStart start = hits.get(0);
            StructureBoundingBox boxBefore = start.getBoundingBox();
            synchronized (start) {
                // Re-check under the per-start monitor: notifyPostProcessAt
                // mutates the monument processed set that isValid reads.
                if (!start.isValidForPostProcess(chunkCoord)) {
                    StructureSpatialIndex.STAT_EMPTY.incrementAndGet();
                    return false;
                }
                start.generateStructure(worldIn, randomIn, new StructureBoundingBox(i, j, i + 15, j + 15));
                start.notifyPostProcessAt(chunkCoord);
                this.superchunk$setStructureStart(start.getChunkPosX(), start.getChunkPosZ(), start);
                // StartMonument rebuilds its box on first post-process of an
                // NBT-loaded start; re-index if the box object was replaced.
                StructureBoundingBox boxAfter = start.getBoundingBox();
                if (boxAfter != boxBefore && boxBefore != null && boxAfter != null) {
                    this.superchunk$spatialIndex.remove(start, boxBefore.minX, boxBefore.minZ, boxBefore.maxX, boxBefore.maxZ);
                    this.superchunk$spatialIndex.addIfAbsent(start, boxAfter.minX, boxAfter.minZ, boxAfter.maxX, boxAfter.maxZ);
                }
            }
            StructureSpatialIndex.STAT_FAST_PATH.incrementAndGet();
            return true;
        }
        // Rare multi-hit: vanilla loop verbatim (iteration order preserved),
        // under the generator monitor exactly as vanilla.
        StructureSpatialIndex.STAT_FALLBACK.incrementAndGet();
        synchronized (this) {
            boolean flag = false;
            ObjectIterator<StructureStart> objectiterator = this.structureMap.values().iterator();
            while (objectiterator.hasNext()) {
                StructureStart structurestart = objectiterator.next();
                if (structurestart.isSizeableStructure() && structurestart.isValidForPostProcess(chunkCoord)
                        && structurestart.getBoundingBox().intersectsWith(i, j, i + 15, j + 15)) {
                    // Per-start monitor nested inside the generator monitor
                    // (lock order this -> start everywhere) so a fallback
                    // placement can never race a fast-path placement of the
                    // same start, which holds only the start monitor.
                    synchronized (structurestart) {
                        structurestart.generateStructure(worldIn, randomIn, new StructureBoundingBox(i, j, i + 15, j + 15));
                        structurestart.notifyPostProcessAt(chunkCoord);
                        this.superchunk$setStructureStart(structurestart.getChunkPosX(), structurestart.getChunkPosZ(), structurestart);
                    }
                    flag = true;
                }
            }
            return flag;
        }
    }

}
