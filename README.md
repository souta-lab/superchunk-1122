# SuperChunk 1.12.2 (`superchunk-1122`)

High-throughput chunk generation and OpenCL GPU terrain offload for **Minecraft 1.12.2 (Cleanroom Loader)**.

Ported and adapted from [TheProKnightGamer/SuperChunk](https://github.com/TheProKnightGamer/SuperChunk) (NeoForge 1.21.1, LGPL-3.0-only) for 1.12.2's two-phase chunk generation architecture.

## Measured performance (2026-12-12)

Chunk generation, MinableRuns protocol (warmup 200 chunk-equivalents, 31 generates per chunk, 21 rounds × 20 chunks, paired AB ordering, base seed 20261212), measured on an OptiPlex 3060 under quiet conditions with JDK 25 against the real 1.12.2 classes:

- **2.47x overall median speedup** (pooled over 2 runs / 42 rounds: vanilla 0.8291 ms/chunk vs fast 0.3361 ms/chunk)
- **2.34x steady-state speedup** on second-half reads (pooled: vanilla 0.7681 vs fast 0.3289 ms/chunk)
- Correctness gate passed on every run: paired-chunk world hash and RNG state match vanilla exactly (bit-exact), 21/21 paired rounds won in both runs

These numbers are from the benchmark harness; in-game instance verification is in progress.

## Requirements
- Minecraft **1.12.2** with **Cleanroom Loader** (Java 21+, LWJGL 3.4.1, MixinBooter 10.5)
- Optional: OpenCL-capable GPU driver with `cl_khr_fp64` for bit-exact GPU terrain offload (`gpu.enabled=true` in `config/superchunk.properties`; falls back cleanly to CPU when unavailable)
- Lighting: **Pulsar** is a required dependency and the base lighting engine: SuperChunk ships no light-propagation engine of its own (decided 2026-12-13), and without Pulsar installed, SuperChunk itself does not load. On top of that base, SuperChunk stacks its own feed/query layers: the primer-to-chunk builder runs alongside Pulsar, and `lithium.blockStateFlags` serves the Forge light hooks from a per-state cache. There are no `lighting.*` config keys anymore; keys left in an existing `superchunk.properties` from older versions are ignored.

## Configuration
Settings live in `config/superchunk.properties`, generated with defaults on first launch. Delete the file to regenerate defaults.

| Key | Default | Range / values |
|---|---|---|
| `config.version` | `3` | migration marker (see below); do not remove |
| `logging.verbose` | `false` | boolean |
| `worldgen.threads` | `auto` | `auto`, or a number clamped to 1–64 |
| `worldgen.fastChunkBuilder` | `true` | boolean |
| `worldgen.fastNoise` | `true` | boolean |
| `worldgen.threadLocalIntCache` | `true` | boolean |
| `chunkio.async` | `true` | boolean |
| `worldgen.prefetch` | `true` | boolean |
| `worldgen.prefetchRadius` | `2` | 0–3 |
| `gpu.enabled` | `false` | boolean (opt-in; falls back to CPU if unavailable) |
| `gpu.desiredFp` | `fp64` | `fp64` / `fp32` / `auto` (aliases: `true` = `fp64`, `false` = `auto`) |
| `gpu.deviceFilter` | *(empty)* | any string, trimmed |
| `gpu.batchLimit` | `32` | 1–128 |
| `gpu.batchWindowMicros` | `500` | 0–50000 |
| `gpu.coalesceThreshold` | `8` | 0–128; below 2 disables coalescing |
| `gpu.coalesceDwellMs` | `1200` | 0–10000 |
| `gpu.coalesceCap` | `64` | 1–1024 |

- `worldgen.threads=auto` is the generated default: on every launch, `auto` resolves to `max(1, min(8, cpus-1))` for the current machine, so the value tracks the hardware instead of freezing the generating machine's CPU count. Matching ignores case and surrounding whitespace.
- A numeric `worldgen.threads` pins the worker count (clamped to 1–64). Setting it back to `auto` restores the dynamic default.
- Invalid values: a missing, blank, or unparsable numeric value falls back to its default, while an out-of-range number is clamped to the range above. A missing or blank boolean falls back to its default; any present value other than `true` (case-insensitive) reads as `false`. A missing, blank, or unknown `gpu.desiredFp` token falls back to `fp64`.
- One-time migrations: a file with `config.version < 3` (a missing, blank, or unparsable `config.version` counts as 0) is migrated once and stamped `config.version=3`. In that single pass, an effective `worldgen.prefetchRadius=1` in a pre-v1 file is rewritten to `2`, an effective `gpu.coalesceDwellMs=250` in a pre-v2 file is rewritten to `1200`, and a numeric `worldgen.threads` equal to the current dynamic default is rewritten to `auto` (effect-preserving today, unfreezing the same-machine case; any other number is treated as an intentional pin and left unchanged). These were the old generated defaults, indistinguishable from explicit choices; after stamping, explicit `1` / `250` / default-equal numbers are respected. If the migration write fails, the file stays unstamped, that launch runs on the unmigrated values, and migration retries next launch. A file stamped newer than `3` is loaded as-is. Do not remove the `config.version` marker, or the migrations above can run again.

## Building & Testing
```bash
./gradlew compileJava test
./gradlew assemble
```

The deployable artifacts are `build/libs/superchunk-1122-<version>.jar` (no classifier, from `jar` + `reobfJar`) and `build/libs/superchunk-1122-<version>-all.jar` (shadow jar with embedded lwjgl-opencl, from `shadowJar` + `reobfShadowJar`). **On Cleanroom, deploy the `-all` jar if GPU/OpenCL offload is wanted**: the plain jar carries only references to `org.lwjgl.opencl.*`, which Cleanroom resolves to LWJGLY's unimplemented LWJGL2-era stubs (`UnsupportedOperationException: … is not implemented by LWJGLY`), so OpenCL initialization always fails and SuperChunk falls back to CPU. The `-all` jar's shadow-relocated `dev.superchunk.shaded.org.lwjgl.opencl.*` bindings bypass LWJGLY entirely (verified on a real Cleanroom server, q-superchunk-port-0228). The plain jar remains usable where a real LWJGL3 OpenCL is already on the classpath, with CPU fallback otherwise: the reobfuscation step rewrites MCP names to SRG names, and skipping it ships a jar that crashes at runtime with `NoSuchFieldError`/`NoSuchMethodError`. `./gradlew assemble` builds both deployable jars. Do **not** deploy the other jars Gradle leaves in `build/libs/`:

- `superchunk-1122-<version>-dev.jar` and `superchunk-1122-<version>-all-dev.jar` are the pre-reobf (MCP-named) intermediates, for dev runs only. Never use `jar` or `shadowJar` alone as the build procedure.

When staging a jar into a test instance, pin the exact file name **and** its sha256 — computed on the source copy right after the build, before any transfer — in the staging record, then verify the staged copy on the target matches that sha256 before launching. Recording the hash only after transfer proves nothing. Selecting by glob, by newest mtime, or by "the jar in `build/libs/`" is forbidden: stale `-all`/`-dev` jars sit next to the deployable one, and a silent mis-pick invalidates the run.

## Architecture & Roadmap
See `../PLAN.md` for the full upstream audit, 1.12.2 portability matrix, and phased implementation plan (Phase 0–3).

## License
GNU Lesser General Public License v3.0 only (`LICENSE`). See `NOTICE` for upstream attributions.
