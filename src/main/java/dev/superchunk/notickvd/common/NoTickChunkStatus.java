package dev.superchunk.notickvd.common;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

/**
 * q-superchunk-port-0277: the 1.12.2 mapping of upstream C2ME's chunk
 * status separation (ServerBlockTicking / ServerEntityTicking /
 * ServerAccessible / ServerAccessibleChunkSending, audit section 2-6).
 *
 * <p>1.12.2 has no status graph or level propagator; the statuses are
 * predicates over structures that already exist:
 * <ul>
 *   <li><b>Accessible</b> — the chunk is loaded and held by the no-tick
 *       loader (PlayerNoTickLoader + Forge force tickets).</li>
 *   <li><b>Sending</b> — a PlayerChunkMapEntry exists and
 *       {@code PlayerChunkMapEntry#sendToPlayers} delivers the chunk. The
 *       loader itself never sends, so there is exactly one send point and
 *       no duplicate-send suppression is needed (see MixinServerBlockTicking).</li>
 *   <li><b>BlockTicking / EntityTicking</b> — the chunk appears in
 *       {@code WorldServer#updateBlocks}' polling iterable and its
 *       entities pass through {@code World#updateEntityWithOptionalForce}.
 *       A chunk that is Accessible but has no player entry is in neither
 *       ticking set; the gates (MixinWorldServerStatusFilter,
 *       MixinWorldStatusGates) enforce exactly this predicate.</li>
 * </ul>
 */
public final class NoTickChunkStatus {

    private NoTickChunkStatus() {
    }

    /** True when the chunk is loader-held (Accessible) but not player-watched: loaded, sent to nobody, ticking nothing. */
    public static boolean isNoTickOnly(World world, int chunkX, int chunkZ) {
        if (!(world instanceof WorldServer)) {
            return false;
        }
        PlayerChunkMap playerChunkMap = ((WorldServer) world).getPlayerChunkMap();
        return playerChunkMap instanceof ChunkTicketManagerExtension extension
                && extension.c2me$isNoTickOnlyChunk(chunkX, chunkZ);
    }
}
