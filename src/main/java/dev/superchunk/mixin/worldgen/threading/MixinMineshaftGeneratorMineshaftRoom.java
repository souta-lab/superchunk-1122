/*
 * Upstream: dev/superchunk/com/ishland/c2me/fixes/worldgen/threading_issues/mixin/threading/MixinMineshaftGeneratorMineshaftRoom.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.worldgen.threading;

import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.StructureMineshaftPieces;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.List;

// 1.21 childEntranceBoxes (List<BoundingBox>) -> 1.12.2 Room.connectedRooms
// (List<StructureBoundingBox>; previously mis-declared as List<Room>, census 2026-12-13).
@Mixin(StructureMineshaftPieces.Room.class)
public class MixinMineshaftGeneratorMineshaftRoom {

    @Mutable
    @Shadow @Final private List<StructureBoundingBox> connectedRooms;

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void superchunk$onInit(CallbackInfo info) {
        this.connectedRooms = Collections.synchronizedList(this.connectedRooms);
    }

}
