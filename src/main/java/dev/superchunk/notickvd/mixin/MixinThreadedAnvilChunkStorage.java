// DETACHED (q-0247 notickvd compile fix, 2026-12-13): 1.21 ThreadedAnvilChunkStorage (ChunkMap) does not exist in 1.12.2. The transcription retargeted it onto PlayerChunkMap.setViewDistance, a method PlayerChunkMap does not have (the radius entry is setPlayerViewRadius(int)); the upstream prepareTickingChunk / prepareAccessibleChunk stages it also hooked have no 1.12.2 stage equivalents (sending is PlayerChunkMapEntry.sendToPlayers).
// TODO(1122): this mixin is not registered in mixins.superchunk.notickvd.json
// and carries no live code. The pre-detach transcription is preserved in git
// history (integrate/full-port-1213 @ f282547) and in the upstream SuperChunk
// repository; revive it only against a real 1.12.2 injection point.
package dev.superchunk.notickvd.mixin;

public abstract class MixinThreadedAnvilChunkStorage {
}
