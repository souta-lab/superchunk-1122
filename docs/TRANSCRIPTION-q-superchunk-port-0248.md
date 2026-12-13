# Transcription report — upstream diag (q-superchunk-port-0248, 2026-12-13)

Unverified transcription: not compile-checked against the full 1.12.2 classpath or
runtime-tested. (Local syntax spot-checks only: `SchedStats` and `Log4jQuietFilter`
compile against log4j-api/core 2.17.1 from the Gradle cache; the remaining files
show no syntax errors, only expected missing-symbol errors without the MC classpath.)

## Created files

- `src/main/java/dev/superchunk/diag/GcAdvisory.java` — from upstream `diag/GcAdvisory.java`
- `src/main/java/dev/superchunk/diag/LogQuieter.java` — from upstream `diag/LogQuieter.java`
- `src/main/java/dev/superchunk/diag/Log4jQuietFilter.java` — from upstream `diag/Log4jQuietFilter.java` (LogQuieter dependency)
- `src/main/java/dev/superchunk/diag/ChunkCensus.java` — from upstream `diag/ChunkCensus.java`
- `src/main/java/dev/superchunk/diag/SchedStats.java` — from upstream `diag/SchedStats.java`

Each file's class javadoc starts with:
`Transcribed from upstream SuperChunk src/main/java/dev/superchunk/diag/<File>.java (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not compile-checked or runtime-tested yet.`

## Changed file

- `src/main/java/dev/superchunk/SuperChunkMod.java` — wiring in `onPreInit`, same order as
  upstream `SuperChunk` constructor (`LogQuieter.install()` → `ChunkCensus.start()` →
  `GcAdvisory.maybeAdvise()`), placed right after the config load (LogQuieter reads
  `logging.verbose`). `GcAdvisory.setConfigDir(...)` (new 1.12.2-only setter, see below)
  is called immediately before `maybeAdvise()`.

## Deviations from upstream

### Common
- Loggers: `com.mojang.logging.LogUtils` / slf4j (`LoggerFactory`) replaced with Log4j2
  `LogManager.getLogger(...)`, keeping upstream logger names where they were explicit
  (`SuperChunk-SchedStats`) and class-name loggers where upstream used `LogUtils.getLogger()`
  (`GcAdvisory`, `ChunkCensus`) — class-name loggers still match LogQueter's
  `dev.superchunk.` own-logger test.
- Java syntax kept as upstream (pattern-matching `instanceof`, `Set.of`, text-free code):
  the 1.12.2 tree already compiles at `--release 21` and uses records/pattern matching, so
  no expansion to pre-record style was needed. No records exist in the upstream files.

### GcAdvisory
- `FMLEnvironment.dist.isDedicatedServer()` → `FMLCommonHandler.instance().getSide().isServer()`
  (physical side; integrated single-player reports CLIENT).
- `FMLPaths.CONFIGDIR.get()` → new static `GcAdvisory.setConfigDir(Path)`, wired from
  `SuperChunkMod.onPreInit` with `event.getModConfigurationDirectory().toPath()`.
  Fallback when unwired: `./config` (upstream explicitly avoided cwd-relative paths;
  on 1.12.2 this fallback only triggers if some other caller invokes `maybeAdvise()` first).
  Also creates the directory if missing instead of upstream's silent return.
- Everything else (GC detection, `user_jvm_args.txt` opt-in write, client hint file,
  `-Dsuperchunk.diag.gcAdvisory` / `-Dsuperchunk.gc.autoConfig`) verbatim. Note: on 1.12.2
  the `user_jvm_args.txt` mechanism is carried over as-is; whether the 1.12.2 launch
  scripts read that file is unverified.

### LogQuieter
- Config read: upstream `SuperChunkConfig.get().getProperty("logging.verbose", "false")`
  → 1.12.2 typed record `SuperChunkMod.config().loggingVerbose()` (the `logging.verbose`
  key, default false). `CONFIG_KEY` constant kept. `-Dsuperchunk.logging.verbose` override
  unchanged. Consequence: `verbose()` must first be decided after `SuperChunkMod`'s config
  load; the wiring in `onPreInit` does this. Any earlier call would cache the defaults-based
  value (upstream had the same early-install shape via `applyEarly()`).
- `OWN_NAMES` (bundled C2ME/FlowSched logger names) kept verbatim although those engines
  do not exist on the 1.12.2 side; harmless, and keeps the own-logger test identical.

### Log4jQuietFilter
- Verbatim except javadoc wording (NeoForge → 1.12.2/Cleanroom config replacement).
  Verified by compiling against log4j-core 2.17.1 (one deprecation note only).
  Runtime risk carried over: assumes Cleanroom's Log4j2 exposes the same
  `Configuration.addFilter` / `CompositeFilter.getFilters()` / context-selector APIs.

### ChunkCensus
- Server handle: `ServerLifecycleHooks.getCurrentServer()` (NeoForge) →
  `FMLCommonHandler.instance().getMinecraftServerInstance()`.
- `server.isRunning()` → `server.isServerRunning()`; `server.execute(Runnable)` →
  `server.callFromMainThread(Callable)` (returns `null`).
- Levels: `server.getAllLevels()` (`ServerLevel`) → `server.worlds` (`WorldServer[]`, null entries skipped).
- Loaded count: `ServerChunkCache.getLoadedChunksCount()` → `ChunkProviderServer.loadedChunks.size()`
  via `level.getChunkProvider()` (sentinel -1 when the provider is not a `ChunkProviderServer`).
- Dimension label: `level.dimension().location().getPath()` → `level.provider.getDimensionType().getName()`.
- Empty-implementation columns (no 1.12.2 counterpart; kept at upstream's -1 sentinel, with
  explanatory comments in code):
  - `item` — upstream reads the FlowSched chunk system via `IChunkSystemAccess`; not present in 1.12.2.
  - `ntManaged` / `ntPending` — upstream reads notickvd `NoTickSystem` via `ChunkTicketManagerExtension`; not present in 1.12.2.
  - `mspt` — no public average-tick-time accessor on 1.12.2 `MinecraftServer` (rolling tick-time
    array is vanilla-internal); fixed at -1.0. Upstream `getAverageTickTimeNanos()` has no equivalent.
  - TerrainPrefetchPool / SuperChunkDiag counters were considered as replacements for the
    FlowSched figures, but both keep their counts in private state with no accessor, so no
    read was wired (config/SuperChunkDiag were not modified, per task scope).
- Enable/period system properties (`superchunk.diag.chunkCensus`, `...chunkCensusMs`) unchanged.

### SchedStats
- Only the logger factory changed (`LoggerFactory` → `LogManager`, same logger name).
  Counter constants and NAMES table are verbatim — including upstream's quirk that
  `NAMES[16]` is `"ticketNoTick"` while constant 16 is named `TICKET_SAME_TARGET`
  (preserved as-is; callers should treat index 16 as the no-tick ticket counter).

### Not wired
- `SchedStats` has no call sites on the 1.12.2 side (upstream call sites live in the
  scheduler, which was out of scope); the class is transcribed standalone, ENABLED-gated
  by `-Dsuperchunk.debug.schedStats` as upstream.
- Config file was not modified (no new keys); everything falls back to system properties
  or constants as upstream.
