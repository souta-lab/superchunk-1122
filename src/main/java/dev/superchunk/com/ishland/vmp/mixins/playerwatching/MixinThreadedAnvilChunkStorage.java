package dev.superchunk.com.ishland.vmp.mixins.playerwatching;

import com.google.common.collect.ImmutableList;
import dev.superchunk.com.ishland.vmp.common.chunkwatching.AreaPlayerChunkWatchingManager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * The player lookup behind upstream's {@code ChunkMap.getPlayers}, without a walk over every
 * player in the level, from VMP's area-based player watching.
 *
 * <p><b>What is left of it.</b> Upstream VMP replaces chunk tracking as a set: it turns the game's
 * {@code applyChunkTrackingView} into a no-op, sends and drops chunks from the listeners of a
 * square area map, and overwrites {@code ChunkTrackingView.isWithinDistance} with a Chebyshev test
 * so the rest of the game agrees with the square. That last overwrite is on a class the client's
 * renderer uses too. The result was a server that sent every player 4,489 chunks at view distance
 * 32 where the game sends 3,653, and a client (with this mod installed) that built and drew
 * 65 x 65 chunk columns where the game draws 3,461.
 *
 * <p>Those three pieces are gone. The game's own code tracks, sends and drops chunks again, in its
 * own shape, including on a view-distance change (its {@code tick()} re-checks every player). What
 * stays is the index: each player is filed under the chunks of the square around their view, kept
 * in step from the one method that changes a view, and the lookup asks only the players filed
 * under the chunk, with the game's own two tests.
 *
 * <p>Nothing else reads the index and no other class depends on this mixin, so it could be left
 * out when another mod hooks the same lookup. Upstream's {@code OverwriteStandDown} keeps it for
 * now; in this tree the stand-down lives in {@code SuperChunkMixinPlugin} (dist.playerIndex).
 *
 * <p>{@code -Dsuperchunk.vmp.verifyTrackedPlayers=true} checks every answer against the game's
 * walk over all players and warns on a difference.
 *
 * <p><b>PORT-NOTEs (1.12.2 adaptation).</b>
 * <ul>
 *   <li>1.12.2 has no {@code ChunkMap} / {@code ChunkTrackingView} / {@code PlayerMap}: the target
 *   is {@link PlayerChunkMap}, players are {@link EntityPlayerMP}, and the per-chunk watching
 *   list lives on {@link PlayerChunkMapEntry}.</li>
 *   <li>There is no {@code getPlayers(ChunkPos, boolean)} method to overwrite in 1.12.2, so the
 *   lookup is added as {@link #vmp$getPlayers} instead of an {@code @Overwrite}. Consumers in
 *   this version read {@code PlayerChunkMapEntry}'s own player list; wiring them to the index
 *   is verification-phase work.</li>
 *   <li>There is no {@code applyChunkTrackingView}: in 1.12.2 a player's view is applied inside
 *   {@code PlayerChunkMap.tick()} itself, so the index is re-filed from the tail of {@code tick()}
 *   (upstream files only on view change; {@code put} on an unchanged view takes the index's
 *   update path).</li>
 *   <li>{@code isChunkTracked} is 1.12.2's entry test ({@code PlayerChunkMapEntry.containsPlayer});
 *   {@code isChunkOnTrackedBorder} has no 1.12.2 counterpart and is approximated by the
 *   Chebyshev edge of the player's watched square.</li>
 *   <li>Logging uses log4j, as everywhere else in this tree (upstream used slf4j).</li>
 * </ul>
 */
@Mixin(PlayerChunkMap.class)
public abstract class MixinThreadedAnvilChunkStorage {

    @Unique
    private static final boolean vmp$VERIFY = Boolean.getBoolean("superchunk.vmp.verifyTrackedPlayers");

    @Unique
    private static final Logger vmp$LOGGER = LogManager.getLogger("SuperChunk-PlayerIndex");

    @Unique
    private static int vmp$mismatches;

    @Shadow @Final private WorldServer world;

    @Shadow @Final private List<EntityPlayerMP> players;

    @Shadow
    public abstract PlayerChunkMapEntry getEntry(int chunkX, int chunkZ);

    @Unique
    private final AreaPlayerChunkWatchingManager vmp$index = new AreaPlayerChunkWatchingManager();

    /** The game's own tracked test, 1.12.2 shape: the chunk has an entry and the player is on it. */
    @Unique
    private boolean vmp$isChunkTracked(EntityPlayerMP player, int x, int z) {
        final PlayerChunkMapEntry entry = this.getEntry(x, z);
        return entry != null && entry.containsPlayer(player);
    }

    /**
     * PORT-NOTE: no 1.12.2 counterpart to upstream's {@code isChunkOnTrackedBorder}; approximated
     * as "tracked, and on the Chebyshev edge of the player's watched square".
     */
    @Unique
    private boolean vmp$isChunkOnTrackedBorder(EntityPlayerMP player, int x, int z) {
        if (!this.vmp$isChunkTracked(player, x, z)) {
            return false;
        }
        final int viewDistance = this.world.getMinecraftServer().getPlayerList().getViewDistance();
        final int dx = Math.abs((MathHelper.floor(player.posX) >> 4) - x);
        final int dz = Math.abs((MathHelper.floor(player.posZ) >> 4) - z);
        return Math.max(dx, dz) == viewDistance;
    }

    /**
     * Keeps the index in step with the views. PORT-NOTE: upstream hooks
     * {@code applyChunkTrackingView}, the one method every view change goes through in 1.21.
     * 1.12.2 applies views inside {@code tick()}, so this re-files every player of this world
     * from the tail of {@code tick()} instead: joining, moving, either side changing the view
     * distance, and leaving all pass through it.
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void vmp$fileViews(CallbackInfo ci) {
        // The view reaches viewDistance + 1 chunks from its centre.
        final int radius = this.world.getMinecraftServer().getPlayerList().getViewDistance() + 1;
        for (EntityPlayerMP player : this.players) {
            if (player.world != this.world) {
                continue;
            }
            this.vmp$index.put(player, MathHelper.floor(player.posX) >> 4, MathHelper.floor(player.posZ) >> 4, radius);
        }
    }

    /** A player who has left this world is out of the index whatever happened to their view. */
    @Inject(method = "removePlayer", at = @At("RETURN"))
    private void vmp$forgetRemoved(EntityPlayerMP player, CallbackInfo ci) {
        this.vmp$index.remove(player);
    }

    /**
     * The lookup, upstream {@code ChunkMap.getPlayers}: ask the players whose view can cover the
     * chunk, not every player in the level, and apply the game's own test to each candidate.
     * PORT-NOTE: added under a mixin-unique name because 1.12.2 {@link PlayerChunkMap} has no
     * method of this shape to overwrite (see class javadoc).
     */
    @Unique
    public List<EntityPlayerMP> vmp$getPlayers(ChunkPos pos, boolean boundaryOnly) {
        final Object[] candidates = this.vmp$index.getPlayersWatchingChunkArray(ChunkPos.asLong(pos.x, pos.z));
        final ImmutableList.Builder<EntityPlayerMP> builder = ImmutableList.builder();

        for (Object candidate : candidates) {
            if (candidate instanceof EntityPlayerMP player
                    && (boundaryOnly
                            ? this.vmp$isChunkOnTrackedBorder(player, pos.x, pos.z)
                            : this.vmp$isChunkTracked(player, pos.x, pos.z))) {
                builder.add(player);
            }
        }

        final List<EntityPlayerMP> found = builder.build();
        if (vmp$VERIFY) {
            this.vmp$verify(pos, boundaryOnly, found);
        }
        return found;
    }

    @Unique
    private void vmp$verify(ChunkPos pos, boolean boundaryOnly, List<EntityPlayerMP> found) {
        int expected = 0;
        boolean same = true;
        for (EntityPlayerMP player : this.players) {
            if (boundaryOnly ? this.vmp$isChunkOnTrackedBorder(player, pos.x, pos.z) : this.vmp$isChunkTracked(player, pos.x, pos.z)) {
                expected++;
                boolean present = false;
                for (EntityPlayerMP other : found) {
                    present |= other == player;
                }
                same &= present;
            }
        }
        if ((!same || expected != found.size()) && vmp$mismatches++ < 20) {
            vmp$LOGGER.warn("[player-index] chunk {} boundaryOnly={}: index answered {} players, the game's walk {} ({} filed in dimension {})",
                    pos, boundaryOnly, found.size(), expected, this.vmp$index.size(), this.world.provider.getDimension());
        }
    }

}
