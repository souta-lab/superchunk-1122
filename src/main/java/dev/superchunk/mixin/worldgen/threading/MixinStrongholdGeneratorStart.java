/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinStrongholdGeneratorStart.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import dev.superchunk.worldgen.threading.asm.MakeVolatile;
import net.minecraft.world.gen.structure.StructureComponent;
import net.minecraft.world.gen.structure.StructureStrongholdPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.List;

/**
 * 1.21 StartPiece -> 1.12.2 Stairs2 (the stronghold start piece): synchronizes the
 * {@code pendingChildren} list and makes {@code lastPlaced}/{@code strongholdPortalRoom}
 * (1.21 previousPiece/portalRoomPiece) volatile for cross-thread visibility - same pattern
 * as MixinNetherFortressGeneratorStart.
 */
@Mixin(StructureStrongholdPieces.Stairs2.class)
public class MixinStrongholdGeneratorStart {

    // Vanilla Stairs2.pendingChildren is NOT final, so no @Final here (census
    // 2026-12-13); @Mutable is kept for the synchronizedList re-assignment.
    @Mutable
    @Shadow public List<StructureComponent> pendingChildren;

    // Vanilla type is StructureStrongholdPieces.PieceWeight (package-private in
    // 1.12.2, cannot be named from this package). The Object-typed @Shadow that
    // stood here fails mixin attach at runtime (descriptor mismatch, proven on
    // the NetherFortress sibling in the integration stage-3 run, 2026-12-13),
    // so the shadow is removed and lastPlaced does NOT get the @MakeVolatile
    // treatment. Restoring it requires declaring the mixin inside the vanilla
    // package (net.minecraft.world.gen.structure) under its own config.

    @MakeVolatile
    @Shadow public StructureStrongholdPieces.PortalRoom strongholdPortalRoom;

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        this.pendingChildren = Collections.synchronizedList(this.pendingChildren);
    }

}
