package dev.superchunk.predictive;

import dev.superchunk.config.PredictiveGen;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.entity.player.EntityPlayerMP;

import java.util.List;
import java.util.UUID;

/**
 * SuperChunk {@code dist.predictiveGen} — the MAIN-THREAD (server-thread) side: per-player
 * velocity tracking and corridor triggering. Transcribed from upstream
 * {@code dev.superchunk.predictive.PredictiveGenTracker}; EMA smoothing, teleport reset,
 * sudden-stop fast path, publish cadence, departed-player sweep and hit-window position
 * feed are upstream's, unchanged.
 *
 * <p><b>Velocity source.</b> Horizontal position deltas measured across ticks
 * ({@code posX/posZ} history), EMA-smoothed — deliberately NOT motion vectors, which are
 * unreliable for elytra/vehicle movement upstream and likewise in 1.12.2.
 *
 * <p>// PORT-NOTE: upstream publishes through NoTickSystem's pending-actions queue to the
 * c2me-sched thread and, while {@code player.priorityBias} is ON, registers predicted
 * MID/END chunks as player sources in c2me's SchedulingManager priority band. Neither
 * NoTickSystem nor SchedulingManager exists in this 1.12.2 tree, and there is no
 * PlayerLatency config. Publishing therefore calls PredictiveChunkLoader directly on the
 * server thread, and the P2 predicted-source feed is dropped (the mid/end chunk
 * computation is retained in {@link #updatePredictedSources} with no sink, so re-adding a
 * priority band later is a one-line change). {@code ServerPlayer} maps to
 * {@code EntityPlayerMP}; {@code getX/getZ} map to {@code posX/posZ}.
 */
public final class PredictiveGenTracker {

    private static final double EMA_ALPHA = 0.3;
    private static final double STOP_DISP_SQ_PER_TICK = 0.1 * 0.1;
    private static final int STOP_CONFIRM_TICKS = 3;
    private static final double TELEPORT_DISTANCE_SQ = 16.0 * 16.0;

    private final PredictiveChunkLoader loader;
    private final Object2ReferenceOpenHashMap<UUID, PlayerMotion> players = new Object2ReferenceOpenHashMap<>();
    private long tickCounter;

    public PredictiveGenTracker(PredictiveChunkLoader loader) {
        this.loader = loader;
    }

    /** The loader this tracker publishes to (owned by the PlayerChunkMap mixin alongside). */
    public PredictiveChunkLoader loader() {
        return this.loader;
    }

    /** Called once per server tick from the PlayerChunkMap mixin (flag already checked there). */
    public void tick(List<EntityPlayerMP> worldPlayers) {
        this.tickCounter++;
        final boolean publish = this.tickCounter % PredictiveGen.RECOMPUTE_INTERVAL_TICKS == 0;

        for (EntityPlayerMP player : worldPlayers) {
            PlayerMotion motion = this.players.get(player.getUniqueID());
            if (motion == null) {
                motion = new PlayerMotion();
                motion.lastX = player.posX;
                motion.lastZ = player.posZ;
                this.players.put(player.getUniqueID(), motion);
                motion.seenTick = this.tickCounter;
                continue;
            }
            motion.seenTick = this.tickCounter;

            final double x = player.posX;
            final double z = player.posZ;
            final double dx = x - motion.lastX;
            final double dz = z - motion.lastZ;
            motion.lastX = x;
            motion.lastZ = z;

            final double distSq = dx * dx + dz * dz;
            if (distSq > TELEPORT_DISTANCE_SQ) {
                motion.emaVx = 0.0;
                motion.emaVz = 0.0;
            } else {
                motion.emaVx += EMA_ALPHA * (dx - motion.emaVx);
                motion.emaVz += EMA_ALPHA * (dz - motion.emaVz);
            }

            // Sudden-stop fast path (upstream): zero the stale EMA and retire immediately
            // after STOP_CONFIRM_TICKS stationary ticks; hit-window feed untouched.
            if (distSq <= STOP_DISP_SQ_PER_TICK) {
                if (motion.stillTicks < STOP_CONFIRM_TICKS && ++motion.stillTicks == STOP_CONFIRM_TICKS) {
                    motion.emaVx = 0.0;
                    motion.emaVz = 0.0;
                    this.retireCorridor(player.getUniqueID(), motion);
                }
            } else {
                motion.stillTicks = 0;
            }

            if (publish) {
                this.publish(player, motion);
            }
        }

        if (publish && this.players.size() != worldPlayers.size()) {
            this.sweepDeparted();
        }
        this.loader.tick();
    }

    private void publish(EntityPlayerMP player, PlayerMotion motion) {
        final double speedBps = Math.sqrt(motion.emaVx * motion.emaVx + motion.emaVz * motion.emaVz) * 20.0;
        final UUID playerId = player.getUniqueID();
        if (speedBps >= PredictiveGen.MIN_SPEED_BPS) {
            motion.corridorActive = true;
            motion.hitFeedTicksRemaining = (int) Math.ceil(PredictiveGen.HIT_WINDOW_SECONDS * 20.0)
                    + 2 * PredictiveGen.RECOMPUTE_INTERVAL_TICKS;
            this.loader.updateCorridor(playerId, motion.lastX, motion.lastZ, motion.emaVx, motion.emaVz);
            this.updatePredictedSources(motion, motion.lastX, motion.lastZ, motion.emaVx, motion.emaVz);
            return;
        }
        this.retireCorridor(playerId, motion);
        if (motion.hitFeedTicksRemaining > 0) {
            motion.hitFeedTicksRemaining -= PredictiveGen.RECOMPUTE_INTERVAL_TICKS;
            this.loader.updatePosition(playerId, motion.lastX, motion.lastZ);
        }
    }

    private void retireCorridor(UUID playerId, PlayerMotion motion) {
        if (motion.corridorActive) {
            motion.corridorActive = false;
            this.loader.removePlayer(playerId);
            this.clearPredictedSources(motion);
        }
    }

    private void sweepDeparted() {
        final ObjectIterator<Object2ReferenceMap.Entry<UUID, PlayerMotion>> iterator =
                this.players.object2ReferenceEntrySet().fastIterator();
        while (iterator.hasNext()) {
            final Object2ReferenceMap.Entry<UUID, PlayerMotion> entry = iterator.next();
            if (entry.getValue().seenTick != this.tickCounter) {
                this.loader.purgePlayer(entry.getKey());
                this.clearPredictedSources(entry.getValue());
                iterator.remove();
            }
        }
    }

    // ===== P2 (player.priorityBias) predicted-source feed =====
    // PORT-NOTE: no SchedulingManager priority band exists in this tree; the diffed
    // mid/end source computation below is retained verbatim but has no registration sink.
    // clearPredictedSources likewise only clears local state.

    private void updatePredictedSources(PlayerMotion motion, double x, double z, double vxPerTick, double vzPerTick) {
        final double lookaheadTicks = PredictiveGen.LOOKAHEAD_SECONDS * 20.0;
        final long endChunk = chunkAt(x + vxPerTick * lookaheadTicks, z + vzPerTick * lookaheadTicks);
        final long midChunk = chunkAt(x + vxPerTick * lookaheadTicks * 0.5, z + vzPerTick * lookaheadTicks * 0.5);
        final long[] newSources = midChunk == endChunk ? new long[]{endChunk} : new long[]{midChunk, endChunk};

        final long[] oldSources = motion.predictedSources;
        for (long oldSource : oldSources) {
            if (!contains(newSources, oldSource)) {
                // PORT-NOTE: was schedulingManager.removePlayerSource(oldSource)
            }
        }
        for (long newSource : newSources) {
            if (!contains(oldSources, newSource)) {
                // PORT-NOTE: was schedulingManager.addPlayerSource(newSource)
            }
        }
        motion.predictedSources = newSources;
    }

    private void clearPredictedSources(PlayerMotion motion) {
        for (long source : motion.predictedSources) {
            // PORT-NOTE: was schedulingManager.removePlayerSource(source)
        }
        motion.predictedSources = EMPTY_SOURCES;
    }

    private static long chunkAt(double x, double z) {
        return net.minecraft.util.math.ChunkPos.asLong(
                net.minecraft.util.math.MathHelper.floor(x) >> 4,
                net.minecraft.util.math.MathHelper.floor(z) >> 4);
    }

    private static boolean contains(long[] array, long value) {
        for (long element : array) {
            if (element == value) return true;
        }
        return false;
    }

    private static final long[] EMPTY_SOURCES = new long[0];

    private static final class PlayerMotion {
        double lastX;
        double lastZ;
        double emaVx;
        double emaVz;
        long seenTick;
        boolean corridorActive;
        int stillTicks;
        int hitFeedTicksRemaining;
        long[] predictedSources = EMPTY_SOURCES;
    }
}
