// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
package dev.superchunk.mixin.lithium.blockentityticking.sleeping;

// NO 1.12.2 EQUIVALENT: WorldServer has no dumpBlockEntityTickers method and
// 1.12.2 has no TickingBlockEntity#getPos() returning null (the sleeping
// placeholder ticker that motivated this guard does not exist).
// Mixin NOT registered.
// Upstream original:
//   @Mixin(ServerLevel.class)
//   @Redirect(method = "dumpBlockEntityTickers",
//             at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;getPos()Lnet/minecraft/core/BlockPos;"))
//   private BlockPos getPosOrOrigin(TickingBlockEntity instance) {
//       BlockPos pos = instance.getPos();
//       return pos == null ? BlockPos.ZERO : pos;
//   }
public class ServerLevelMixin {
}
