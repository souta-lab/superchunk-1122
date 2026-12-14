# Changelog

All notable changes to SuperChunk 1.12.2 (`superchunk-1122`) are documented here.

## [0.1.0-alpha.2] — 2026-12-13

The full-port release: the remaining upstream feature bundles were
integrated onto `main` and gated (unit tests + real-instance co-load
runs), the Lithium optimisation group was ported in 1.12.2 form, and
the Vulkan compute path was confirmed live on real hardware.

### Added
- Full-port integration (2026-12-13, `45f561f`): parallel populate
  plumbing, worldgen details, Lithium tick + rest bundles, NoTickVD,
  pregen/diagnostics, ser250 — integrated behind compile / test /
  real-run gates (FATAL 0 in both the full co-load set and the reduced
  Lithium set).
- Lithium optimisation group ported to 1.12.2 forms: tick bundle,
  shapes, palette counting (PalettedContainer recount + resize copy,
  q-0271), block fluid flow on `BlockDynamicLiquid` (q-0272), and the
  BlockLightHook layer on top of Pulsar (q-0262, below).
- Pulsar layering (q-0262): Pulsar is the required base lighting
  engine; SuperChunk's own lighting-adjacent optimisations now layer
  on top of it instead of replacing it. The plugin's ChunkFastBuilder
  stand-down detection was split out so it is decided independently.
- Parallel populate (`worldgen.populateParallel`): populate runs on a
  worker pool with per-provider pool lifecycle management. Real-run
  gate (2026-12-13): FATAL 0, zero populate failures across ~900k task
  executions per run, and world output equivalent to the sequential
  path within the pre-existing run-to-run nondeterminism floor of the
  prefetch pipeline (entity spawn / decoration ordering; OFF-vs-OFF
  control runs diverge by the same amount). It initially shipped
  default-off because the submission path resubmitted frontier chunks
  at a high rate (measured ~75M no-op submissions over a 280 s
  session). The dedup fix has landed (sc-partial2-1213): submissions
  are now held (`PopulatePool.submitHeld`) — a key stays tracked after
  its task completes until the chunk reports populated or is replaced,
  so neighbour re-scans no longer re-execute no-op populate runs.
  It remains **off by default (opt-in)** pending a 0-tick bit-exactness
  gate (`q-superchunk-port-0300`); set `worldgen.populateParallel=true`
  in `config/superchunk.properties` to enable it.

### Fixed
- `TickNextTick list out of synch` crash in `WorldServer.tickUpdates`
  under fast movement and heavy chunk loading (`WorldServerTickSyncMixin`):
  off-thread `updateBlockTick` / `scheduleBlockUpdate` calls from
  `ChunkSystem` disk loads (`AnvilChunkLoader#loadChunk__Async`) and
  parallel `populate` workers are now queued lock-free and drained on
  the server thread before `tickUpdates` / `getPendingBlockUpdates` /
  `isUpdateScheduled`.
- pop254 §6 blockers for parallel populate (2026-12-13):
  - #1 `loadedChunks` race: with `populateParallel` on, the provider
    map is swapped for fastutil's synchronised wrapper at construction.
  - #4 DecorationBiomes frame leak: the frame bracket moved to a
    try/finally `@WrapOperation` on the single generator-populate
    invoke inside `Chunk.populate`, so a throwing populate can no
    longer poison a pooled worker thread.
  - #5 `PopulatePool.close()` had no callers: pools are now owned by
    `PopulatePoolRegistry` and closed on world unload / server stop,
    with submission counters logged.
  - A genLock → populate-join lock-order inversion that deadlocked
    the first `populateParallel=true` real run (batch generation
    cascading into a nested `provideChunk` whose join waited on
    populate workers blocked on the same lock): populate joins now
    skip when the current thread still holds the generation lock
    through an outer frame.
  - Two further defects caught by the same real runs: a public static
    helper on a mixin class (boot-time `InvalidMixinException`), and a
    `@WrapOperation` call missing the wrapped invoke's receiver
    argument (`IncorrectArgumentCountException`).
- Crash on world generation: the `NoiseGeneratorOctaves` mixin
  injection descriptor declared 4 `int` parameters where vanilla's
  `generateNoiseOctaves` takes 6, so the injection failed fatally
  (`require=1`) and the server crashed even with SuperChunk alone.
  Found by the first real-instance co-load test; descriptor corrected
  for both MCP and SRG names (`8cdfe61`, q-0212).
- Real-environment (SRG) names for the FastChunkBuilder fast path,
  which previously fell back to the per-block path on production
  names, plus version-agnostic OpenCL initialisation (`54a85d8`,
  q-0222).
- Cleanroom deployment: the `-all` jar bypasses LWJGLY's
  unimplemented stubs via shadow-relocated LWJGL3 bindings
  (`1087f84`, q-0229). This applies to Vulkan as well: the plain jar
  cannot load `org.lwjgl.vulkan` classes on Cleanroom and silently
  falls back to CPU (confirmed 2026-12-13); **deploy the `-all` jar
  for GPU offload**.

### Compatibility
- Automatic stand-downs, re-verified on a real instance with the full
  co-load set (VintageFix, LoliASM, UniversalTweaks, StellarCore,
  Pulsar, Alfheim, RedCore): chunk-IO mixins stand down for
  UniversalTweaks; ChunkFastBuilder stands down for
  Alfheim/Phosphor/Hesperus; the Lithium shapes + tick bundles stand
  down for LoliASM; the lighting layer stays enabled on Pulsar.

### Verified
- Unit gate: 115 tests / 0 failures / 0 errors / 8 skipped (VK tests
  skip without a Vulkan device) / 28 suites.
- Real-instance runs (Cleanroom dedicated server): full co-load set
  and reduced set boot, generate and stop cleanly, FATAL 0.
- Vulkan compute on real hardware (2026-12-13, PC / RX 6400):
  `Vulkan compute device: AMD Radeon RX 6400 (RADV NAVI24)
  (fp64=true)` and `SuperChunk Vulkan GPU backend ready` with the
  `-all` jar — no CPU fallback. (Bit-exactness and speed of the VK
  terrain kernels themselves rest on the PC opt-loop harness ledger:
  VK 1.6090 → 0.2387 ms/chunk, CPU 1.1431 → 0.3815 ms/chunk,
  bit-exact gate passed.)
- Benchmarks (MinableRuns protocol, OptiPlex 3060, JDK 25, quiet
  conditions): **2.47x overall median** and **2.34x steady-state**
  chunk-generation speedup over vanilla, with bit-exact world hash
  and RNG state on every paired round (21/21 in both runs). Harness
  numbers, not in-game FPS claims.

### Known limitations
- `worldgen.populateParallel` is opt-in (`false` by default; set
  `worldgen.populateParallel=true` in `config/superchunk.properties` to
  enable).
- Deep-surface optimization: 1.12.2 adaptation landed via
  `MixinSurfaceGradientRandom` + `MixinSurfaceSystemFast` (paired with
  `MixinSurfaceColumnMemo`); 1.18+ `SurfaceRules` shortcuts are N/A on
  1.12.2.
- Additional Lithium ports & hygiene: ported `collections.gamerules`
  (`GameRulesMixin`) and `world.temperature_cache` (`BiomeMixin`) to
  1.12.2, removed 95 detached 1.21-only mixin stubs from `src/main/java`,
  eliminated all `compileJava` Mixin AP warnings (0 warnings), and added
  guardrail/regression tests (`NoUnregisteredMixinsTest`,
  `WorldServerTickSyncMixinTest`, `GameRulesMixinWiringTest`,
  `BiomeTemperatureNoiseCacheTest`).
- Client-side verification: `runClient` + integrated singleplayer world
  join (`pulsar-0.7.7-beta.jar` co-load) verified under `Xvfb` / Mesa;
  hardware-GPU visual soak remains recommended before final release.
- Upstream mod-compat shims (Distant Horizons / Skein / misc) are
  intentionally out of scope for now (2026-12-13 decision); the
  stand-down set above is unaffected.

### Requirements
- Minecraft **1.12.2** with **Cleanroom Loader** (Java 25, LWJGL
  3.4.1, MixinBooter 10.5)
- Pulsar (required dependency, base lighting engine)
- Optional: Vulkan-capable GPU with fp64 for GPU terrain offload
  (`gpu.enabled=true`, `-all` jar); falls back to CPU when
  unavailable.

## [0.1.0-alpha.1] — 2026-12-12 (first public release)

Initial public release of the 1.12.2 / Cleanroom port of SuperChunk (upstream: TheProKnightGamer/SuperChunk for NeoForge 1.21.1, LGPL-3.0-only).

### Included
- Phase 1A CPU worldgen: ThreadLocalIntCache, FastChunkBuilder bulk primer conversion, EndIslandCache (`5e98bd9`).
- Phase 1B: AsyncAnvilIo parallel save drain and TerrainPrefetchPool (`7f83833`).
- FastNoiseOctaves CPU noise optimisation with bit-exact parity against vanilla (`945ca73`), and WorldGenMinable chunk-direct placement with row runs (`2fbeeb3`).
- OpenCL GPU terrain offload: MC 1.12.2 kernels for Overworld / Nether / End with an fp64 bit-exact parity harness (`6618083`, `fb3522a`, `e106071`, `8675238`), batch prefetch sessions and an accumulating coalescing dispatcher (`7203dc1`, `7f36e26`, `592a61e`).
- Configuration in `config/superchunk.properties` with one-time migrations stamped by `config.version` (reaching version 3 in this release), including `worldgen.threads=auto`.
- Measured performance published in the README: 2.47x overall median / 2.34x steady-state chunk-generation speedup under the MinableRuns protocol (PC benchmark, 2026-12-12).

### Known issues at release
- On Cleanroom, the plain jar cannot initialise OpenCL (LWJGLY stub) and falls back to CPU. (Fixed on `main` after this release by the `-all` jar change above.)
- The world-generation crash fixed by `8cdfe61` was present in this release's code and was only caught by real-instance testing after release.

## License

LGPL-3.0-only. See `LICENSE` and `NOTICE` in the repository.
