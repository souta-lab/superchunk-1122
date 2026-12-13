package dev.superchunk.mixin.dist;

import dev.superchunk.config.PredictiveGen;
import dev.superchunk.predictive.PredictiveChunkLoader;
import dev.superchunk.predictive.PredictiveGenTracker;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.world.WorldServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * SuperChunk {@code dist.predictiveGen} — the once-per-tick server hook that drives the
 * per-player velocity tracker. Transcribed from upstream
 * {@code dev.superchunk.mixin.MixinChunkMapPredictiveGen} (1.21 {@code ChunkMap} maps to
 * 1.12.2 {@code PlayerChunkMap}; package {@code dev.superchunk.mixin.dist} per port layout).
 *
 * <p>// PORT-NOTE: upstream injects HEAD of {@code ChunkMap.tick()V} (once per server tick
 * per world). 1.12.2 PlayerChunkMap has no per-tick method called on that cadence; its
 * per-player entry point is {@code updateMovingPlayer(EntityPlayerMP)}, invoked per player
 * per tick from PlayerList. The hook therefore injects there and de-duplicates to once per
 * world tick via {@code world.getTotalWorldTime()} (tracker.tick would otherwise advance
 * once per player).
 * // FIRING-AUDIT 2026-12-13: this hook originally named {@code updatePlayerPosition},
 * a method that does not exist anywhere in 1.12.2 (the transcription invented it from the
 * upstream name); with require = 0 the injector was silently skipped and PredictiveGen
 * never ticked in production. Corrected to the real 1.12.2 name below.
 * {@code require = 0} keeps a renamed/absent target non-fatal, matching upstream's
 * defensive stance, and @Inject (no @Overwrite) avoids collisions with mods that also hook
 * chunk-send paths (VintageFix/LoliASM/UniversalTweaks/StellarCore/Pulsar/Alfheim).
 *
 * <p>// PORT-NOTE: upstream builds the tracker from the world's DistanceManager
 * (NoTickSystem) + SchedulingManager. Neither exists here; the tracker is built from a
 * PredictiveChunkLoader over this world's ChunkProviderServer
 * ({@code ((WorldServer) world).getChunkProvider()}), created lazily on first ticked tick
 * so construction happens long after the provider exists. View distance comes from the
 * shadowed {@code playerViewRadius} field.
 *
 * <p>Flag OFF: one static-final-equivalent check, nothing allocates.
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinPlayerChunkMapPredictiveGen {

    @Shadow
    @Final
    public WorldServer world;

    @Shadow
    private int playerViewRadius;

    @Unique
    private PredictiveGenTracker superchunk$predictiveTracker;

    @Unique
    private long superchunk$lastTickTime = Long.MIN_VALUE;

    @Inject(method = "updateMovingPlayer", at = @At("HEAD"), require = 0)
    private void superchunk$predictiveTick(EntityPlayerMP player, CallbackInfo ci) {
        if (!PredictiveGen.ENABLED) return;
        PredictiveGen.refresh();
        if (!PredictiveGen.ENABLED) return;
        final long now = this.world.getTotalWorldTime();
        if (now == this.superchunk$lastTickTime) return; // once per world tick (see above)
        this.superchunk$lastTickTime = now;

        PredictiveGenTracker tracker = this.superchunk$predictiveTracker;
        if (tracker == null) {
            tracker = new PredictiveGenTracker(
                    new PredictiveChunkLoader(this.world.getChunkProvider()));
            tracker.loader().setViewDistance(this.playerViewRadius);
            this.superchunk$predictiveTracker = tracker;
            PredictiveGen.logBootLine();
        } else {
            tracker.loader().setViewDistance(this.playerViewRadius);
        }
        tracker.tick(superchunk$chunkLoadingPlayers(this.world));
    }

    /**
     * The players vanilla loads chunks for: spectators only while the
     * spectatorsGenerateChunks gamerule is on (upstream {@code ChunkMap.skipPlayer}).
     * // PORT-NOTE: 1.12.2 GameRules holds this as the string key
     * "spectatorsGenerateChunks"; WorldServer#getGameRules().getBoolean(String) is the
     * MCP name (no GameRules.RULE_* constant enum in this version).
     */
    @Unique
    private static List<EntityPlayerMP> superchunk$chunkLoadingPlayers(WorldServer world) {
        // PORT-NOTE: 1.12.2 World#playerEntities is List<EntityPlayer>; a WorldServer only
        // ever holds EntityPlayerMP instances, so the narrowing cast below is safe.
        List<EntityPlayerMP> players = new ArrayList<>(world.playerEntities.size());
        for (net.minecraft.entity.player.EntityPlayer entityPlayer : world.playerEntities) {
            players.add((EntityPlayerMP) entityPlayer);
        }
        if (world.getGameRules().getBoolean("spectatorsGenerateChunks")) {
            return players;
        }
        for (EntityPlayerMP player : players) {
            if (player.isSpectator()) {
                List<EntityPlayerMP> loading = new ArrayList<>(players.size());
                for (EntityPlayerMP candidate : players) {
                    if (!candidate.isSpectator()) {
                        loading.add(candidate);
                    }
                }
                return loading;
            }
        }
        return players;
    }
}
