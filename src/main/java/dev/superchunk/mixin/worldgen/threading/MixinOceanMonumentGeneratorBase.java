/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinOceanMonumentGeneratorBase.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.gen.structure.StructureOceanMonumentPieces;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Marker mixin targeting {@link StructureOceanMonumentPieces.MonumentBuilding}
 * so {@code SuperChunkMixinPlugin.postApply} triggers
 * {@code ASMTransformerMakeVolatile} on this class.
 *
 * <p>{@code sourceRoom} ({@code field_175845_o}) and {@code coreRoom}
 * ({@code field_175844_p}) have package-private type {@code RoomDefinition} in
 * 1.12.2 and cannot be declared as {@code @Shadow} from this package without a
 * descriptor mismatch; {@code ASMTransformerMakeVolatile} marks them
 * {@code ACC_VOLATILE} directly by field name in {@code postApply}.
 */
@Mixin(StructureOceanMonumentPieces.MonumentBuilding.class)
public class MixinOceanMonumentGeneratorBase {
}
