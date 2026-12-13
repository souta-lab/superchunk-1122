/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStructureChecker.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


/**
 * 1.12.2 adaptation: 1.21 has no direct equivalent target - StructureCheck's
 * loadedChunks/featureChecks maps do not exist in 1.12.2; stronghold/structure lookup
 * state lives in MapGenStructure.structureMap (chunk-coords -> structure name) plus the
 * per-generator start caches. The upstream mechanism (synchronize the shared lookup
 * maps at construction) is applied to structureMap, the one such shared mutable map
 * MapGenStructure owns. The upstream storeFullResults forEach-locking has no 1.12.2
 * counterpart (no such method/map pair) and is dropped.
 */
@Mixin(MapGenStructure.class)
public class MixinStructureChecker {

    // Raw type: the 1.12.2 key/value types (chunk-pos key) are verified at integration;
    // only the synchronization mechanism is transcribed here.
    @Mutable
    @Shadow protected Long2ObjectMap<StructureStart> structureMap;

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        this.structureMap = Long2ObjectMaps.synchronize(this.structureMap);
    }

}
