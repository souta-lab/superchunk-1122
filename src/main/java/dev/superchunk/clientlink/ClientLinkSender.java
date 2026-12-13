package dev.superchunk.clientlink;

import net.minecraft.entity.player.EntityPlayerMP;

/**
 * Added to the per-player sender state by {@code MixinEntityPlayerMPClientLink}.
 *
 * <p>// PORT-NOTE: upstream adds this to {@code PlayerChunkSender} (one instance per player).
 * 1.12.2 has no per-player sender object — PlayerChunkMap/PlayerChunkMapEntry are per-world /
 * per-chunk-position — so the interface is added to {@link EntityPlayerMP} instead, the
 * per-connection player object that exists for exactly the lifetime of a sender.
 */
public interface ClientLinkSender {
    /**
     * Server thread. The player's client asked for the link. The sender records the grant
     * parameters and, once every hook of the clientlink mixins has been seen running, turns
     * the link on and tells the client so.
     */
    void superchunk$requestLink(EntityPlayerMP player, int maxChunksPerTick, int maxInFlightChunks, int flags);

    boolean superchunk$linked();

    /**
     * PORT-NOTE-added: upstream activated the link inside onChunkBatchReceivedByClient (the
     * batch-ack hook). 1.12.2 has no batch acks, so the PlayerChunkMap tick hook calls this
     * each tick; it activates a pending link when all hooks have been seen, then grants.
     */
    void superchunk$activatePendingLink();

    /**
     * PORT-NOTE-added (entry-mixin hook): prune expired in-flight batches, then report
     * whether this linked player may be sent one more chunk now (in-flight count and the
     * per-tick ClientLink budget both allow it). Upstream enforced the same bounds at
     * sendNextChunks HEAD.
     */
    boolean superchunk$canSendChunk();

    /** PORT-NOTE-added (entry-mixin hook): one chunk was just sent to this player. */
    void superchunk$noteChunkSent();

    /** PORT-NOTE-added (map-mixin hook): the camera-order flag from the grant. */
    boolean superchunk$cameraOrder();
}
