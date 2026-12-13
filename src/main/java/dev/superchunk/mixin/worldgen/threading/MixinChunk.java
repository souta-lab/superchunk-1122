/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinChunk.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Upstream body is entirely commented out (CMETrackingMap wrap of ChunkAccess.structureStarts).
 * 1.12.2 Chunk has no structureStarts map at all (structure starts are persisted via
 * MapGenStructureData NBT, not held per-chunk), so there is nothing to transcribe.
 * Kept as an empty shell for upstream traceability; NOT registered in register-a.txt.
 */
@Mixin(Chunk.class)
public abstract class MixinChunk {

}
