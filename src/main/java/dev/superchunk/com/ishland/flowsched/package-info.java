/**
 * FlowSched (upstream {@code com.ishland.flowsched}) — ported subset and
 * closure record for the scheduler core.
 *
 * <p><b>Ported:</b> {@code structs/SimpleObjectPool} and
 * {@code util/Assertions} (schedcore lane), and — since 2026-12-13, the
 * c2me-port lane — the scheduler core itself:
 * {@code scheduler/StatusAdvancingScheduler}, {@code scheduler/ItemStatus},
 * {@code scheduler/ItemTicket}, {@code scheduler/ItemHolder},
 * {@code scheduler/KeyStatusPair} and
 * {@code structs/DynamicPriorityQueue}. The core's consumer is the C2ME
 * chunk system port ({@code dev.superchunk.com.ishland.c2me.rewrites.
 * chunksystem.common.ChunkSystem} / {@code ChunkStage}), which advances
 * 1.12.2 chunks through a four-stage lifecycle under ticket demand. The
 * earlier closure of this package (schedcore, 2026-12-13) was reversed by
 * the owner's ruling that a missing literal counterpart is not a ground
 * for non-porting; the status lifecycle the core advances is the 1.12.2
 * one, defined by the consumer.
 *
 * <p>Adaptations from upstream, all forced by the 1.12.2 target:
 * <ul>
 *   <li>{@code ItemStatus.upgradeToThis} returns
 *       {@link java.util.concurrent.CompletableFuture} instead of RxJava3's
 *       {@code Completable}; RxJava3 is not part of the 1.12.2 / Cleanroom
 *       runtime and is not a dependency of this build.</li>
 *   <li>Tickets are one-shot (upstream keeps them until released): a
 *       ticket completes and releases when its target is reached, and
 *       downgrades are driven by the item's owner (the chunk system's
 *       tick sweep), matching how 1.12.2's {@code PlayerChunkMap} — not
 *       the scheduler — owns chunk unload.</li>
 *   <li>Dependencies are gates only and never create demand on the
 *       dependency holder (upstream propagates demand through them):
 *       in 1.12.2 an external actor unloads chunks on its own schedule,
 *       and demand propagation could resurrect a just-unloaded chunk.</li>
 *   <li>{@code executor/ExecutorManager} is ported (partial-prod lane,
 *       2026-12-13): the scheduler's worker loops run through a
 *       dedicated priority-aware manager instance instead of raw
 *       threads, and {@code structs/SimpleObjectPool} gained its
 *       production consumer — the scheduler pools its per-call
 *       completion lists through it. The owner-drained main-thread
 *       queue is unchanged.</li>
 * </ul>
 */
package dev.superchunk.com.ishland.flowsched;
