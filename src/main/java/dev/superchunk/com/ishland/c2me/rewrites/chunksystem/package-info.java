/**
 * C2ME chunk system rewrite (upstream
 * {@code com.ishland.c2me.rewrites.chunksystem}) — 1.12.2 port record.
 *
 * <p><b>Ported (2026-12-13, c2me-port lane; supersedes the schedcore
 * closure recorded here earlier the same day):</b>
 * {@code common/ChunkSystem} and {@code common/ChunkStage} in this
 * package. The owner's ruling was that the absence of the literal 1.21
 * types is not a ground for non-porting: what is ported is the
 * <em>meaning</em> — status-progressed, dependency-ordered, parallel
 * chunk generation/loading — re-expressed on the lifecycle 1.12.2
 * actually has ({@code ChunkProviderServer.provideChunk} /
 * {@code loadChunk}, {@code PlayerChunkMap}).
 *
 * <p>The translation, concretely:
 * <ul>
 *   <li>Upstream {@code ChunkStatus} ladder &rarr; {@link
 *       dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkStage}
 *       (EMPTY &rarr; BASE &rarr; ACCESSIBLE &rarr; POPULATED). BASE is
 *       materialisation (disk load or {@code generateChunk}) on scheduler
 *       workers; ACCESSIBLE is registration in {@code loadedChunks} plus
 *       {@code onLoad} on the server thread — exactly the point vanilla
 *       {@code provideChunk} returns at; POPULATED is the vanilla
 *       {@code Chunk.populate} cascade, gated on the 3&times;3
 *       neighbourhood being ACCESSIBLE and run on workers under the
 *       per-generator lock.</li>
 *   <li>Upstream {@code TheChunkSystem} (a
 *       {@code StatusAdvancingScheduler} subclass) &rarr; {@code ChunkSystem}
 *       driving the FlowSched scheduler core ported under
 *       {@code dev.superchunk.com.ishland.flowsched.scheduler}.</li>
 *   <li>Co-load safety: {@code loadedChunks} is only mutated on the
 *       server thread, generation serialises on the prefetch wiring's
 *       per-generator lock, and unload remains {@code PlayerChunkMap}'s
 *       decision (reconciled by a tick sweep). Nothing here swaps the
 *       chunk map or touches Forge's {@code ChunkIOExecutor} paths, so
 *       the VintageFix / Forge surfaces the old closure worried about
 *       are not engaged. Eligibility is the prefetch wiring's discipline:
 *       the three exact vanilla generator classes only, gated by
 *       {@code worldgen.chunkSystem} (default on, kill switch off).</li>
 * </ul>
 *
 * <p><b>Still not ported, unchanged from the closure:</b> status
 * separation (§2-6) and ensure-status (§2-16) presuppose a ticking /
 * lighting status split that 1.12.2 does not have; {@code async_chunkio}
 * as a standalone unit stays as-is — its one 1.12.2-shaped stage (async
 * disk read) is realised inside the chunk system instead: BASE performs
 * {@code IChunkLoader.loadChunk} on scheduler workers, the same call
 * Forge's {@code ChunkIOProvider} stage 1 performs off-thread.
 */
package dev.superchunk.com.ishland.c2me.rewrites.chunksystem;
