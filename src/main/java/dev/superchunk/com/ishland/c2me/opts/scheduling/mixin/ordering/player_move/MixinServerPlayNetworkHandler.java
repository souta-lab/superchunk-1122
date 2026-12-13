package dev.superchunk.com.ishland.c2me.opts.scheduling.mixin.ordering.player_move;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Player-move ordering optimisation, transcribed from upstream SuperChunk (1.21.1)
 * {@code dev.superchunk.com.ishland.c2me.opts.scheduling.mixin.ordering.player_move.MixinServerPlayNetworkHandler}.
 *
 * <p>Upstream ships this class with every handler commented out (only the
 * {@code @Shadow player} field is live): the ChunkMap.move-before-Entity.move ordering and
 * the double-update suppression were abandoned upstream. This transcription preserves that
 * exact state — same package path, same shadow, handlers present but commented — with MCP
 * (stable_39) names substituted in the commented code.
 *
 * <p>// PORT-NOTE: upstream targets {@code ServerGamePacketListenerImpl} /
 * {@code ServerPlayer} ({@code handleMovePlayer} -> {@code ServerPlayer.move(MoverType,Vec3)}
 * -> {@code ServerChunkCache.move}). 1.12.2 equivalents: {@code NetHandlerPlayServer} /
 * {@code EntityPlayerMP} ({@code processPlayer(CPacketPlayer)} ->
 * {@code Entity.move(MoverType,float,float,float)} (MCP: {@code moveEntity}) ->
 * {@code ChunkProviderServer} has no player-move hook; PlayerChunkMap position updates run
 * from {@code updatePlayerPosition}). If this ordering is ever revived here it belongs on
 * {@code NetHandlerPlayServer.processPlayer} INVOKE points, not on the transcribed 1.21
 * targets. Registered in mixins.superchunk.c2me.json; gated by {@code dist.playerMoveOrdering}
 * (and the master dist gate) in SuperChunkMixinPlugin.
 */
//    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V", shift = At.Shift.BEFORE))
//    private void movePacketBeforePlayerMove(CallbackInfo ci) {
//        this.player.level().getChunkSource().move(this.player);
//    }
//
//    @Redirect(
//            method = "handleMovePlayer",
//            slice = @Slice(
//                    from = @At(
//                            value = "INVOKE",
//                            target = "Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"
//                    )
//            ),
//            at = @At(
//                    value = "INVOKE",
//                    target = "Lnet/minecraft/server/level/ServerChunkCache;move(Lnet/minecraft/server/level/ServerPlayer;)V"
//            )
//    )
//    private void movePacketAvoidDoubleUpdate(ServerChunkCache instance, ServerPlayer player) {
//        // no-op
//    }
@Mixin(NetHandlerPlayServer.class)
public class MixinServerPlayNetworkHandler {

    @Shadow public EntityPlayerMP player;

}
