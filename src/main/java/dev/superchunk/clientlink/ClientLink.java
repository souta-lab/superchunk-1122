package dev.superchunk.clientlink;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The server half of the fast path for clients that run the SuperChunk Client mod ({@code dist.clientLink}).
 * Transcribed from upstream 1.21.1 (see its javadoc for the full design).
 *
 * <p>// PORT-NOTE (1.12.2 shape): upstream hooks the per-player {@code PlayerChunkSender}
 * (sendNextChunks / collectChunksToSend / onChunkBatchReceivedByClient) and relies on vanilla
 * chunk-batch acks. 1.12.2 has neither: sending is {@code PlayerChunkMap.tick()} ->
 * {@code PlayerChunkMapEntry.sendToPlayers()}, and there are no acks at all. The port therefore:
 * <ul>
 * <li>keeps all of upstream's constants, budget accounting, camera-order key math and probe
 *     caps, applied to {@code List<PlayerChunkMapEntry>} pending lists instead of a
 *     {@code LongSet pendingChunks} + {@code ChunkMap.getChunkToSend};</li>
 * <li>treats "in flight" as chunks sent and not yet expired: with no acks to release them,
 *     the mixins prune batches older than (ack floor + maxInFlightMillis) on each tick —
 *     the same queue/time-bound structure, expiry instead of acknowledgement;</li>
 * <li>measures the smoothed tick time itself (EWMA between tickCounter changes) because
 *     {@code MinecraftServer.getCurrentSmoothedTickTime()} does not exist in 1.12.2;</li>
 * <li>activates a pending link from the PlayerChunkMap tick hook instead of the ack hook.</li>
 * </ul>
 * A client that never says hello is sent to exactly as before: every hook returns at once for
 * a player that is not linked. Singleplayer/LAN hosts (memory connections upstream;
 * {@code MinecraftServer.isSinglePlayer()} here) are left alone.
 */
public final class ClientLink {
    public static final int PROTOCOL = 1;
    public static final int FLAG_CAMERA_ORDER = 1;
    /** A linked connection gets at most one answer to a repeated hello per this many nanoseconds (one second). */
    public static final long REPEAT_HELLO_GAP_NANOS = 1_000_000_000L;
    private static final int VANILLA_MAX_PER_TICK = 64;
    /** Chunks this close to the player (squared, in chunks) are never ranked down for being behind. */
    private static final int NEAR_SQ = 9;
    /** cos(70 degrees): half of the cone that counts as "in front". */
    private static final float CONE_COS = 0.342F;
    /** A chunk behind the player ranks like one in front that is twice as far away. */
    private static final float BEHIND_WEIGHT = 4.0F;
    /** Not-ready chunks looked at per call beyond the number wanted, so a slow generator cannot make every tick walk the whole list. */
    private static final int EXTRA_PROBES = 128;
    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-ClientLink");

    // ---- server thread only ---------------------------------------------------------------------
    /** Set by the hooks of any sender, linked or not: proof that each of them is in place. */
    public static boolean sawBeforeSend, sawCollect, sawAfterSend;
    private static int budgetTick = Integer.MIN_VALUE;
    private static long budgetUsedNanos;
    private static double nanosPerChunk = 60_000.0;
    private static long statCalls, statNanos, statMaxNanos, statPending, statProbes, statSent;

    // PORT-NOTE: EWMA of real tick duration (ms), measured in newTick; upstream reads
    // MinecraftServer.getCurrentSmoothedTickTime(), which 1.12.2 does not have.
    private static double smoothedTickMillis = 50.0;
    private static long lastTickWallNanos = -1L;

    private ClientLink() {
    }

    /** Server thread: a client asked for the link. PORT-NOTE: player resolved by the network handler. */
    static void onHello(ClientLinkPayloads.Hello hello, EntityPlayerMP player) {
        if (!ClientLinkConfig.ENABLED || hello.protocol() != PROTOCOL || player == null) {
            return; // no answer: the client stays on the normal path
        }
        if (player.world.getMinecraftServer().isSinglePlayer()) {
            return; // PORT-NOTE: upstream memoryConnection check — vanilla already sends all ready chunks
        }
        if (!((Object) player instanceof ClientLinkSender sender)) {
            return; // the mixin is not on the player
        }
        int perTick = Math.max(1, Math.min(hello.maxChunksPerTick(), ClientLinkConfig.MAX_CHUNKS_PER_TICK));
        int flags = hello.flags() & (ClientLinkConfig.CAMERA_ORDER ? FLAG_CAMERA_ORDER : 0);
        sender.superchunk$requestLink(player, perTick, ClientLinkConfig.MAX_IN_FLIGHT_CHUNKS, flags);
    }

    /**
     * Tell the client what it was granted. Called by the sender when it turns the link on ({@code first}), and
     * again when a linked client repeats its hello, at most once per {@link #REPEAT_HELLO_GAP_NANOS} and
     * without a log line.
     */
    public static void grant(EntityPlayerMP player, int perTick, int maxInFlight, int flags, boolean first) {
        ClientLinkNetwork.CHANNEL.sendToPlayer(
                new ClientLinkPayloads.Grant(PROTOCOL, perTick, maxInFlight, flags), player);
        if (!first) {
            return;
        }
        LOGGER.info("[SuperChunk-ClientLink] {} is linked: up to {} chunks per tick, {} in flight{}",
                player.getGameProfile().getName(), perTick, maxInFlight,
                (flags & FLAG_CAMERA_ORDER) != 0 ? ", chunks in view first" : "");
    }

    /**
     * Server-thread time this tick may spend on chunk packets past vanilla's 64 per player: half of what the
     * server's recent ticks leave of 45 ms, and never more than the configured figure.
     * PORT-NOTE: tick time is our own EWMA (see class doc).
     */
    static long tickBudgetNanos(MinecraftServer server) {
        double headroom = (45.0 - smoothedTickMillis) * 0.5;
        return (long) (Math.max(0.0, Math.min(ClientLinkConfig.TICK_BUDGET_MILLIS, headroom)) * 1e6);
    }

    /**
     * How many chunks a linked sender may put in this tick's batch: what it asked for up to vanilla's 64, and
     * past that only what still fits in the tick's allowance at the measured cost of building a chunk packet.
     */
    public static int limitForTick(MinecraftServer server, int wanted) {
        if (wanted <= VANILLA_MAX_PER_TICK) {
            return wanted;
        }
        newTick(server);
        long left = tickBudgetNanos(server) - budgetUsedNanos;
        long extra = left <= 0L ? 0L : (long) (left / Math.max(1_000.0, nanosPerChunk));
        return (int) Math.min(wanted, VANILLA_MAX_PER_TICK + extra);
    }

    /** A linked sender built and queued {@code chunks} chunk packets in {@code nanos}. */
    public static void account(MinecraftServer server, int chunks, long nanos) {
        if (chunks <= 0 || nanos <= 0L) {
            return;
        }
        double sample = Math.min((double) nanos / chunks, nanosPerChunk * 4.0 + 20_000.0);
        nanosPerChunk += (sample - nanosPerChunk) / 16.0;
        if (chunks > VANILLA_MAX_PER_TICK) {
            newTick(server);
            budgetUsedNanos += nanos * (chunks - VANILLA_MAX_PER_TICK) / chunks;
        }
    }

    private static void newTick(MinecraftServer server) {
        int tick = server.getTickCounter();
        if (tick != budgetTick) {
            // PORT-NOTE: first tick-counter change after boot has no previous wall stamp.
            long now = System.nanoTime();
            if (lastTickWallNanos >= 0L && budgetTick != Integer.MIN_VALUE) {
                double sampleMs = (now - lastTickWallNanos) / 1_000_000.0;
                // Clamp wild samples (debugger pauses, long GC) the way a smoothed average would not move.
                sampleMs = Math.max(0.0, Math.min(sampleMs, 1000.0));
                smoothedTickMillis += (sampleMs - smoothedTickMillis) / 16.0;
            }
            lastTickWallNanos = now;
            budgetTick = tick;
            budgetUsedNanos = 0L;
        }
    }

    /**
     * PORT-NOTE-added helper: upstream's camera-weighted distance key for one chunk position,
     * extracted from {@link #select} so the PlayerChunkMap tick hook can re-rank the pending
     * list with exactly the same math. {@code yawRadians} is the player's rotationYaw in radians.
     */
    public static float cameraKey(ChunkPos pos, ChunkPos center, float yawRadians, boolean cameraOrder) {
        float fx = -(float) Math.sin(yawRadians), fz = (float) Math.cos(yawRadians);
        int dx = pos.x - center.x, dz = pos.z - center.z;
        float key = (float) dx * dx + (float) dz * dz;
        if (cameraOrder && key > NEAR_SQ && dx * fx + dz * fz < CONE_COS * (float) Math.sqrt(key)) {
            key *= BEHIND_WEIGHT;
        }
        return key;
    }

    /**
     * The next {@code count} entries to send to a linked player: the ready ones among the pending entries,
     * nearest first, with chunks outside a 140 degree cone around the player's view direction ranked as if
     * they were twice as far away when {@code cameraOrder} is set. Entries that are not ready stay pending;
     * at most {@code count + 128} candidates are looked at.
     *
     * <p>PORT-NOTE: upstream probes {@code ChunkMap.getChunkToSend(pos)} per candidate; the
     * 1.12.2 ready-test is {@code entry.getChunk() != null && entry.getChunk().isPopulated()}
     * (the exact predicate PlayerChunkMapEntry.sendToPlayers applies before sending).
     */
    public static List<PlayerChunkMapEntry> select(List<PlayerChunkMapEntry> pending, ChunkPos center,
                                                   EntityPlayerMP player, int count, boolean cameraOrder) {
        int size = pending.size();
        if (count <= 0 || size == 0) {
            return new ArrayList<PlayerChunkMapEntry>();
        }
        long t0 = System.nanoTime();
        float yaw = player.rotationYaw * ((float) Math.PI / 180.0F);
        long[] order = new long[size];
        int i = 0;
        for (PlayerChunkMapEntry entry : pending) {
            ChunkPos pos = entry.getPos();
            float key = cameraKey(pos, center, yaw, cameraOrder);
            // keys are not negative, so their float bits sort like the numbers; the index breaks ties
            order[i] = ((long) Float.floatToIntBits(key) << 32) | i;
            i++;
        }
        Arrays.sort(order, 0, i);
        // Snapshot the pending list once: probes below index into it by the sorted order.
        PlayerChunkMapEntry[] byIndex = pending.toArray(new PlayerChunkMapEntry[size]);
        List<PlayerChunkMapEntry> out = new ArrayList<PlayerChunkMapEntry>(Math.min(count, i));
        int probes = 0, maxProbes = Math.min(i, count + EXTRA_PROBES);
        for (; probes < maxProbes && out.size() < count; probes++) {
            PlayerChunkMapEntry entry = byIndex[(int) order[probes]];
            if (entry.getChunk() != null && entry.getChunk().isPopulated()) {
                out.add(entry);
            }
        }
        long nanos = System.nanoTime() - t0;
        statCalls++;
        statNanos += nanos;
        statMaxNanos = Math.max(statMaxNanos, nanos);
        statPending += size;
        statProbes += probes;
        statSent += out.size();
        if (statCalls >= 200) {
            LOGGER.info("[SuperChunk-ClientLink] choosing chunks, last {} calls: {} us on average, {} us at most; {} pending, {} looked at and {} sent per call; "
                    + "{} us to build a packet; tick allowance now {} ms",
                statCalls, statNanos / statCalls / 1000L, statMaxNanos / 1000L, statPending / statCalls, statProbes / statCalls, statSent / statCalls,
                (long) (nanosPerChunk / 1000.0), String.format(java.util.Locale.ROOT, "%.1f", tickBudgetNanos(player.world.getMinecraftServer()) / 1e6));
            statCalls = statNanos = statMaxNanos = statPending = statProbes = statSent = 0L;
        }
        return out;
    }
}
