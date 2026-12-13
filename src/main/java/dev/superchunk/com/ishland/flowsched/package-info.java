/**
 * FlowSched (upstream {@code com.ishland.flowsched}) — ported subset and
 * closure record for the scheduler core.
 *
 * <p><b>Ported:</b> {@code structs/SimpleObjectPool} and
 * {@code util/Assertions} only. Both have live consumers in this tree.
 *
 * <p><b>Deliberately not ported</b> (schedcore closure, 2026-12-13; port
 * audit §11 addendum in {@code superchunk-integrate-1213/AUDIT-2026-12-13.md}):
 * the scheduler core — {@code scheduler/StatusAdvancingScheduler},
 * {@code scheduler/ItemTicket} / {@code TicketSet} / {@code ItemHolder},
 * {@code structs/DynamicPriorityQueue} and
 * {@code executor/ExecutorManager}. Grounds, all verified against the code
 * on both sides:
 *
 * <ul>
 *   <li>Every upstream consumer of the core is the 1.21 chunk status /
 *   ticket pipeline: {@code TheChunkSystem} is the only
 *   {@code StatusAdvancingScheduler} subclass; the remaining consumers are
 *   C2ME's {@code SchedulingManager}, notickvd's {@code PlayerNoTickLoader} /
 *   {@code StuckLoadSweeper}, {@code NewChunkHolderVanillaInterface} and
 *   {@code UnreachableChunkWait}. {@code DynamicPriorityQueue}'s only
 *   upstream consumers are {@code SchedulingManager} and
 *   {@code ExecutorManager} themselves.</li>
 *   <li>That pipeline's subject matter does not exist in 1.12.2: the patched
 *   Minecraft sources contain no {@code ChunkStatus} at all (grep: zero
 *   hits) and no {@code ChunkHolder} / {@code ThreadedAnvilChunkStorage} /
 *   ticket levels; the chunk lifecycle is
 *   {@code ChunkProviderServer.provideChunk} / {@code loadChunk} —
 *   synchronous methods — plus {@code PlayerChunkMap}. There is no status
 *   to advance and no holder to attach tickets to.</li>
 *   <li>The scheduler API is RxJava-shaped ({@code ItemStatus.upgradeToThis}
 *   returns {@code io.reactivex.rxjava3.core.Completable}). RxJava3 is not
 *   part of the 1.12.2 / Cleanroom runtime and is not a dependency of this
 *   build; upstream embeds it via JarJar in the NeoForge build. Embedding a
 *   reactive runtime solely to power an engine with no possible consumer
 *   would only reproduce the state the audit records for SchedStats
 *   (§6-17: transcribed, no consumer, DETACHED).</li>
 *   <li>The corresponding consumers in this tree were adapted without
 *   FlowSched, and record why in place: {@code PredictiveChunkLoader}'s
 *   PORT-NOTE ("1.12.2 has no c2me notickvd pipeline (no NoTickSystem,
 *   GlobalExecutors, FlowSched tickets, DistanceManager tickets)"), the
 *   {@code dist.*} note in {@code SuperChunkConfig} ("(1.12.2 has no
 *   notickvd/FlowSched ticket pipeline)"), and {@code PlayerNoTickLoader}'s
 *   TODO(1122) stand-alone state.</li>
 *   <li>No scheduler in this tree needs dynamic priorities:
 *   {@code TerrainPrefetchPool} scans pre-sorted static ring offsets
 *   (distance-squared order, computed once), {@code PopulatePool} is per-key
 *   dedup + FIFO, and {@code AsyncAnvilIo} is striped future chains. A
 *   priority that can be rewritten after submission has no consumer.</li>
 * </ul>
 *
 * <p>{@code ExecutorManager} (audit §3-3) stays "partial": its role is
 * covered by the fixed pools named above. If a future 1.12.2 subsystem ever
 * grows a genuine status-advancement contract of its own, this closure is
 * the record to revisit — not the upstream chunk pipeline.
 */
package dev.superchunk.com.ishland.flowsched;
