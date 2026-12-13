// DETACHED (q-0247 notickvd compile fix, 2026-12-13): 1.21 ChunkTicketManager / DistanceManager ticket system has no 1.12.2 counterpart class. The transcription targeted net.minecraft.server.management.PlayerChunkMap, but PlayerChunkMap has no ticket lifecycle to hook: its per-pass method is tick() (not the transcribed updateChunks), its view-distance entry is setPlayerViewRadius(int) (not setViewDistance), and EntityPlayerMP exposes chunkCoordX/chunkCoordZ (not chunkXPos/chunkZPos), so the transcribed handler signatures have no real targets. Because of this, NoTickSystem is not constructed from any live mixin; NoTickSystem / PlayerNoTickLoader compile standalone but are not wired into the effective path (see ChunkTicketManagerExtension and MixinMinecraftServer, which now guards the cast).
// TODO(1122): this mixin is not registered in mixins.superchunk.notickvd.json
// and carries no live code. The pre-detach transcription is preserved in git
// history (integrate/full-port-1213 @ f282547) and in the upstream SuperChunk
// repository; revive it only against a real 1.12.2 injection point.
package dev.superchunk.notickvd.mixin;

public abstract class MixinChunkTicketManager {
}
