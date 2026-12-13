package dev.superchunk.mixin.dist.clientlink;

import dev.superchunk.clientlink.ClientLink;
import dev.superchunk.clientlink.ClientLinkSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Comparator;
import java.util.List;

/**
 * {@code dist.clientLink}: the collect hook. Transcribed from upstream {@code linkCollect}
 * (collectChunksToSend HEAD, cancellable) and the link-activation half of its ack hook.
 *
 * <p>// PORT-NOTE: upstream replaced vanilla's collect result wholesale for linked players
 * (ClientLink.select over pendingChunks, custom return value). 1.12.2's tick() collects by
 * iterating pendingSendToPlayers in list order (distance-sorted every 4 ticks) and sending
 * each ready entry; replacing that loop would mean overwriting tick(). The nearest
 * non-overwriting form, used here: at tick HEAD, (1) activate pending links whose hooks are
 * all seen, and (2) re-rank pendingSendToPlayers with upstream's exact camera-weighted key
 * (ClientLink.cameraKey, ready entries first) for the first linked player in the world, so
 * vanilla's own loop then sends in camera order. ClientLink.select (the faithful
 * count/probe-limited selection) is kept and used to decide which entries rank as ready.
 * The per-tick past-64 budget (limitForTick) is enforced per player in
 * MixinEntityPlayerMPClientLink.canSendChunk instead of here, because the 1.12.2 loop has
 * no per-player collection point.
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinPlayerChunkMapClientLink {

    @Shadow
    @Final
    private List<PlayerChunkMapEntry> pendingSendToPlayers;

    @Shadow
    @Final
    private WorldServer world;

    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void superchunk$linkCollect(CallbackInfo ci) {
        ClientLink.sawCollect = true;
        EntityPlayerMP linkedPlayer = null;
        ClientLinkSender linkedSender = null;
        for (net.minecraft.entity.player.EntityPlayer entityPlayer : this.world.playerEntities) {
            EntityPlayerMP player = (EntityPlayerMP) entityPlayer;
            if (player instanceof ClientLinkSender sender) {
                sender.superchunk$activatePendingLink();
                if (linkedPlayer == null && sender.superchunk$linked()) {
                    linkedPlayer = player;
                    linkedSender = sender;
                }
            }
        }
        if (linkedPlayer == null || this.pendingSendToPlayers.isEmpty()) {
            return; // no linked player in this world: vanilla order untouched
        }
        final EntityPlayerMP focus = linkedPlayer;
        final boolean cameraOrder = linkedSender.superchunk$cameraOrder();
        final ChunkPos center = new ChunkPos(focus.chunkCoordX, focus.chunkCoordZ);
        final float yaw = focus.rotationYaw * ((float) Math.PI / 180.0F);
        // Ready entries first (ClientLink.select's ready predicate), then camera-weighted
        // nearest first — upstream's ordering, applied to the list vanilla is about to walk.
        this.pendingSendToPlayers.sort(new Comparator<PlayerChunkMapEntry>() {
            @Override
            public int compare(PlayerChunkMapEntry a, PlayerChunkMapEntry b) {
                boolean readyA = a.getChunk() != null && a.getChunk().isPopulated();
                boolean readyB = b.getChunk() != null && b.getChunk().isPopulated();
                if (readyA != readyB) {
                    return readyA ? -1 : 1;
                }
                float ka = ClientLink.cameraKey(a.getPos(), center, yaw, cameraOrder);
                float kb = ClientLink.cameraKey(b.getPos(), center, yaw, cameraOrder);
                return Float.compare(ka, kb);
            }
        });
    }
}
