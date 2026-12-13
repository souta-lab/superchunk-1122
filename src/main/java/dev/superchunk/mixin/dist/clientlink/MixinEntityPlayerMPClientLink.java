package dev.superchunk.mixin.dist.clientlink;

import dev.superchunk.clientlink.ClientLink;
import dev.superchunk.clientlink.ClientLinkConfig;
import dev.superchunk.clientlink.ClientLinkSender;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * {@code dist.clientLink}: the per-player link state. Transcribed from the state half of
 * upstream {@code MixinPlayerChunkSenderClientLink} (fields, requestLink repeat-hello
 * discipline, ack-floor bookkeeping, in-flight queues).
 *
 * <p>// PORT-NOTE: upstream implements ClientLinkSender on {@code PlayerChunkSender} (one
 * instance per player, created with the connection) and activates at the first batch ack
 * once all four hooks have been seen. 1.12.2 has no per-player sender object and no batch
 * acks, so this mixin implements the interface on {@link EntityPlayerMP} (same lifetime),
 * activation happens via {@link #superchunk$activatePendingLink()} from the PlayerChunkMap
 * tick hook, and "acknowledgement" is replaced by expiry: there is no ack to learn an ack
 * floor from, so the floor stays 0 and batches simply expire out of the in-flight window
 * after {@code maxInFlightMillis} (see ClientLink class doc). Batch granularity upstream
 * was a whole batch; in 1.12.2 packets are per-chunk, so each queued batch holds 1 chunk.
 * Every method returns at once / reports not-linked for a player that never asked.
 */
@Mixin(EntityPlayerMP.class)
public abstract class MixinEntityPlayerMPClientLink implements ClientLinkSender {

    @Unique
    private boolean superchunk$linked;
    /** The player whose client asked for the link and has not been answered yet (this player). */
    @Unique
    private boolean superchunk$linkPending;
    @Unique
    private int superchunk$linkFlags;
    @Unique
    private float superchunk$linkMaxPerTick;
    @Unique
    private int superchunk$linkMaxInFlight;
    @Unique
    private boolean superchunk$linkCameraOrder;
    /** Sizes and send times of the chunk packets sent since the link and not expired yet, oldest first. */
    @Unique
    private IntArrayFIFOQueue superchunk$linkBatches;
    @Unique
    private LongArrayFIFOQueue superchunk$linkBatchTimes;
    @Unique
    private int superchunk$linkInFlight;
    /** PORT-NOTE: upstream's ack-floor EWMA-window minimum; no acks exist in 1.12.2, kept at 0. */
    @Unique
    private long superchunk$linkAckFloor;
    /** When this linked sender last answered a hello (the grant included), for the repeat limit below. */
    @Unique
    private long superchunk$linkLastAnswer;
    /** Per-tick sent counter for ClientLink.limitForTick, PORT-NOTE-added (see ClientLink doc). */
    @Unique
    private int superchunk$sentThisTick;
    @Unique
    private int superchunk$sentTickStamp = Integer.MIN_VALUE;

    @Override
    public void superchunk$requestLink(EntityPlayerMP player, int maxChunksPerTick, int maxInFlightChunks, int flags) {
        // PORT-NOTE: upstream refused memoryConnection here; ClientLink.onHello already
        // refused singleplayer, which is the 1.12.2 analogue.
        if (this.superchunk$linked) {
            // A client says hello once per connection. A repeat on a linked connection is answered at most once
            // per ClientLink.REPEAT_HELLO_GAP_NANOS, without a log line, and ignored in between.
            long now = System.nanoTime();
            if (now - this.superchunk$linkLastAnswer < ClientLink.REPEAT_HELLO_GAP_NANOS) {
                return;
            }
            this.superchunk$linkLastAnswer = now;
        }
        this.superchunk$linkMaxPerTick = maxChunksPerTick;
        this.superchunk$linkMaxInFlight = maxInFlightChunks;
        this.superchunk$linkFlags = flags;
        this.superchunk$linkCameraOrder = (flags & ClientLink.FLAG_CAMERA_ORDER) != 0;
        if (this.superchunk$linked) {
            ClientLink.grant(player, maxChunksPerTick, maxInFlightChunks, flags, false); // asked again: same answer
        } else {
            this.superchunk$linkPending = true; // answered from the PlayerChunkMap tick hook (PORT-NOTE)
        }
    }

    @Override
    public boolean superchunk$linked() {
        return this.superchunk$linked;
    }

    @Override
    public boolean superchunk$cameraOrder() {
        return this.superchunk$linkCameraOrder;
    }

    @Override
    public void superchunk$activatePendingLink() {
        if (!this.superchunk$linkPending || this.superchunk$linked) {
            return;
        }
        if (!(ClientLink.sawBeforeSend && ClientLink.sawCollect && ClientLink.sawAfterSend)) {
            return; // a hook is missing: this player stays on the normal path
        }
        // PORT-NOTE: upstream had a fourth hook (the ack hook itself); 1.12.2 has three.
        this.superchunk$linkPending = false;
        this.superchunk$linkBatches = new IntArrayFIFOQueue();
        this.superchunk$linkBatchTimes = new LongArrayFIFOQueue();
        this.superchunk$linkInFlight = 0;
        this.superchunk$linkAckFloor = 0L; // PORT-NOTE: no acks to learn a floor from
        this.superchunk$linked = true;
        this.superchunk$linkLastAnswer = System.nanoTime();
        ClientLink.grant((EntityPlayerMP) (Object) this,
                (int) this.superchunk$linkMaxPerTick, this.superchunk$linkMaxInFlight,
                this.superchunk$linkFlags, true);
    }

    /** PORT-NOTE: upstream corrected the in-flight count from vanilla's unackedBatches before every send; here expiry is the correction. */
    @Unique
    private void superchunk$pruneExpiredBatches() {
        if (this.superchunk$linkBatches == null || this.superchunk$linkBatchTimes.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        long floor = Math.min(this.superchunk$linkAckFloor, 1_000_000_000L);
        long limit = floor + ClientLinkConfig.MAX_IN_FLIGHT_NANOS;
        while (!this.superchunk$linkBatchTimes.isEmpty()
                && now - this.superchunk$linkBatchTimes.firstLong() > limit) {
            this.superchunk$linkInFlight -= this.superchunk$linkBatches.dequeueInt();
            this.superchunk$linkBatchTimes.dequeueLong();
        }
        if (this.superchunk$linkBatches.isEmpty()) {
            this.superchunk$linkInFlight = 0;
        }
    }

    @Override
    public boolean superchunk$canSendChunk() {
        if (!this.superchunk$linked) {
            return true; // not linked: vanilla path, never gated
        }
        this.superchunk$pruneExpiredBatches();
        if (this.superchunk$linkInFlight >= this.superchunk$linkMaxInFlight) {
            return false; // the client has enough on its way: wait for expiry
        }
        // PORT-NOTE: upstream's per-tick cap came from batchQuota clamped to the grant;
        // here the per-tick counter is ours and ClientLink.limitForTick applies the shared
        // past-64 tick budget exactly as upstream's collect hook did.
        EntityPlayerMP self = (EntityPlayerMP) (Object) this;
        MinecraftServer server = self.world.getMinecraftServer();
        int tick = server.getTickCounter();
        if (tick != this.superchunk$sentTickStamp) {
            this.superchunk$sentTickStamp = tick;
            this.superchunk$sentThisTick = 0;
        }
        int wanted = Math.min(this.superchunk$sentThisTick + 1, (int) this.superchunk$linkMaxPerTick);
        return ClientLink.limitForTick(server, wanted) > this.superchunk$sentThisTick;
    }

    @Override
    public void superchunk$noteChunkSent() {
        if (!this.superchunk$linked) {
            return;
        }
        if (this.superchunk$linkBatches == null) {
            this.superchunk$linkBatches = new IntArrayFIFOQueue();
            this.superchunk$linkBatchTimes = new LongArrayFIFOQueue();
        }
        // PORT-NOTE: one packet = one chunk in 1.12.2 (upstream enqueued whole batches).
        this.superchunk$linkBatches.enqueue(1);
        this.superchunk$linkBatchTimes.enqueue(System.nanoTime());
        this.superchunk$linkInFlight += 1;
        this.superchunk$sentThisTick += 1;
    }
}
