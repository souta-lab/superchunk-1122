# q-superchunk-port-0248: C2ME threadstate transcription to 1.12.2 (2026-12-13)

Unverified transcription: not compile-checked or runtime-tested yet (per task: speed first).

## Upstream usage found (grep of upstream-SuperChunk/src)

- Reporting is event-driven only; no periodic watchdog class upstream:
  - `base/mixin/report/MixinDedicatedServerWatchdog.java`: prepends `ThreadInstrumentation.printState(ThreadInfo)` to the ServerWatchdog crash report, and dumps every `ThreadInstrumentation.entrySet()` entry via `printState(name, threadId, state)` into a CrashReportCategory. Defensive try/catch per thread.
  - `rewrites/chunksystem/mixin/MixinMinecraftServer.java`: during shutdown wait, throttled (2s, after 10s) INFO dump of `printState(...)` for all tracked threads.
- Instrumentation call sites (not transcribed, out of scope): `ThreadInstrumentation.getCurrent().begin(new SyncLoadWork(...))` in `MixinServerChunkManager`, and `.begin(new ChunkTaskWork(...))` in chunksystem statuses (`ReadFromDisk`, `ReadFromDiskAsync`, `ServerAccessible`, `ServerBlockTicking`, `ServerEntityTicking`, `VanillaWorldGenerationDelegate`, notickvd `MixinServerAccessibleChunkSending`).

## Files created / changed

Base dest: `src/main/java/dev/superchunk/com/ishland/c2me/base/common/threadstate/`

1. `ThreadState.java` — transcribed.
2. `ThreadInstrumentation.java` — transcribed.
3. `RunningWork.java` — transcribed verbatim (plus header javadoc).
4. `SyncLoadWork.java` — transcribed with tag degradation (below).
5. `ThreadStateWatchdog.java` — NEW 1122-side receiver: periodic (default 30s) aggregation over `ThreadInstrumentation.entrySet()` + `ThreadMXBean` states; WARN-logs threads RUNNABLE/BLOCKED ≥60s with upstream `printState` trace; DEBUG per-state aggregate. Idempotent `start()`; knobs `superchunk.threadstate.watchdog.{enabled,intervalSeconds,thresholdSeconds}`.
6. `src/main/java/dev/superchunk/SuperChunkMod.java` — import + one line `ThreadStateWatchdog.start();` in `onPreInit` (upstream reporting mixins are unconditional, so start is unconditional modulo the enabled property).

All files carry the required header javadoc:
`Transcribed from upstream C2ME (bundled in SuperChunk) <relpath> (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.`
(ThreadStateWatchdog cites ThreadInstrumentation.java as its source, noted as new-in-body.)

## Deviations from upstream (degraded / dropped references)

- `ThreadState.WorkClosable`: record → plain final class (record-style accessors kept). `ArrayDeque.toArray(RunningWork[]::new)` (Java 11+) → `toArray(new RunningWork[0])`.
- `ThreadInstrumentation`: Guava `ThreadFactoryBuilder` → plain daemon `ThreadFactory` named `ThreadStateHolderCleaner` (no Guava dep assumption on 1122 side); `Thread.threadId()` (Java 19+) → `Thread.getId()`; `String.indent(4)` (Java 12+) → local `indent()` helper; `ThreadLocal.withInitial` lambda → explicit Supplier (same semantics); generics explicitly parameterized (no diamond surprises).
- `SyncLoadWork`: record → plain final class; 1.21-only fields degraded to tags: `ServerLevel world` → `String world`, `ChunkPos chunkPos` → `int chunkX/int chunkZ`, `ChunkStatus targetStatus` → `String targetStatus` (status name tag). `TimeUtil.formatElapsedTime` (upstream `base/common/util`, not in this task's file set) → local minimal elapsed formatter (ns/us/ms/s/min, integer truncation). `world.dimension().location()` dropped with the ServerLevel field.
- `ThreadStateWatchdog`: none upstream to deviate from — new minimal periodic form as specified; reuses upstream `printState`/`entrySet` reporting shape and defensive-catch style. Logger is log4j2 (`SuperChunk-ThreadStateWatchdog`) per 1122 side, not slf4j.
- Not transcribed (out of scope, no 1122 callers wired): `ChunkTaskWork`, the two reporting mixins, and all `begin(...)` instrumentation call sites. `SyncLoadWork` therefore currently has no 1122 caller.
