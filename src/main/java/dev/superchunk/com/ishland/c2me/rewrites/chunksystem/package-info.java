/**
 * C2ME chunk system rewrite (upstream
 * {@code com.ishland.c2me.rewrites.chunksystem}) — closure record.
 *
 * <p><b>Deliberately not ported</b> (schedcore closure, 2026-12-13; port
 * audit §11 addendum in {@code superchunk-integrate-1213/AUDIT-2026-12-13.md}):
 * {@code TheChunkSystem}, the {@code statuses/*} set and
 * {@code async_chunkio/*}. This package-info is the whole content of the
 * package in this tree. Grounds, verified against the code on both sides:
 *
 * <ul>
 *   <li>Upstream, {@code TheChunkSystem extends
 *   StatusAdvancingScheduler<ChunkPos, ChunkState, ChunkLoadingContext,
 *   NewChunkHolderVanillaInterface>}: it advances chunks through
 *   {@code NewChunkStatus} (a wrapper of
 *   {@code net.minecraft.world.level.chunk.status.ChunkStatus}) and drives
 *   {@code net.minecraft.server.level.ChunkHolder} / {@code ChunkMap} /
 *   {@code ThreadedAnvilChunkStorage}. None of those types exist in
 *   1.12.2 — the patched Minecraft sources contain no {@code ChunkStatus}
 *   at all (grep: zero hits) and no chunk holder class; the lifecycle is
 *   {@code ChunkProviderServer.provideChunk(int, int)} /
 *   {@code loadChunk(int, int)}, synchronous methods that must return the
 *   chunk, plus {@code PlayerChunkMap} for sending.</li>
 *   <li>The sibling units that presuppose the same concept — status
 *   separation (§2-6 of the port audit) and ensure-status-before-callback
 *   (§2-16) — are already classified N/A for this exact root cause. This
 *   unit differs only in size, not in kind.</li>
 *   <li>A wholesale replacement would have to take over
 *   {@code ChunkProviderServer} / {@code PlayerChunkMap} semantics, which
 *   is the surface VintageFix swaps (chunk-map swap, per
 *   {@code SuperChunkMixinPlugin}'s audit notes) and that Forge's
 *   {@code ChunkIOExecutor} / dormant-chunk machinery hooks. The port's
 *   absolute compatibility rule forbids that.</li>
 *   <li>The one stage with a 1.12.2-shaped equivalent, async disk read
 *   ({@code statuses/ReadFromDiskAsync}), is already provided by the
 *   platform: Forge's {@code ChunkIOExecutor} / {@code ChunkIOProvider}
 *   run {@code AnvilChunkLoader.loadChunk__Async} on an IO pool and
 *   {@code loadEntities} on the server thread. See the closure paragraph
 *   in {@code dev.superchunk.chunkio.AsyncAnvilIo}'s class documentation
 *   (q-superchunk-port-0249).</li>
 * </ul>
 */
package dev.superchunk.com.ishland.c2me.rewrites.chunksystem;
