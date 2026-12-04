# SuperChunk 1.12.2 Phase 2 — OpenCL Terrain Kernels & fp64 Bit-Exact Parity Report

- **Date (UTC)**: 2026-12-04
- **Lane**: `superchunk-phase2` (`q-superchunk-port-0003`)
- **Repository**: `/home/hatch/workspace/superchunk-port/superchunk-1122`
- **Target**: Minecraft 1.12.2 / Cleanroom Loader (Java 21, LWJGL 3.4.1 OpenCL)

---

## 1. Delivered Components

### OpenCL C Kernels (`src/main/resources/assets/superchunk/kernels/`)
- **`mc1122_noise.cl`**:
  - Precision-parameterized (`double` default with `cl_khr_fp64`, `float` under `-DUSE_FP32`) with `#pragma OPENCL FP_CONTRACT OFF` at file scope to match Java IEEE-754 two-rounding semantics.
  - Exact op-for-op port of Minecraft 1.12.2 `NoiseGeneratorImproved` (`grad`, `grad2`, `fade`, `lerp`) and `NoiseGeneratorOctaves` (2D `ySize == 1` path and 3D `ySize == 33` column path, **faithfully preserving the vanilla 1.12.2 Y-cell cache `if (j4 == 0 || l4 != prevL4)`** and `% 16777216L` octave wrap).
  - Compact 256-byte `uchar` permutation table per octave (56 octaves total = 14,336 B perms + 1,344 B offsets = **15.7 KiB** constant world noise data).
- **`mc1122_overworld.cl`**:
  - `mc1122_overworld_heightmap` (`globalWorkSize = numChunks * 25`, 1 work-item per `(chunk, gx, gz)` column): exact port of `ChunkGeneratorOverworld.generateHeightmap`, including IEEE-754 `float` 5×5 biome smoothing, Amplified branch, `depthNoise` shaping, `float`-divided `mainNoiseScale`, and top-3-layer (`l1 > 29`) blend.
  - `mc1122_overworld_blocks` (`globalWorkSize = numChunks * 512`, 1 work-item per 4×8×4 cell): exact port of `ChunkGeneratorOverworld.setBlocksInChunk` trilinear interpolation writing `ChunkPrimer.data` (`ushort[65536]`, index `x << 12 | z << 8 | y`).

### Java OpenCL Host & Parity Harness (`src/main/java/dev/superchunk/gpu/`)
- **`CLProgram.java`**: Refcounted `cl_program` wrapper (double-free guarded), single build-options choke point (`effectiveOptions`), `getBinary()` / `buildFromBinary()`, per-thread command queues, typed buffer/arg helpers, and optimal 1D work-group dispatch.
- **`CLProgramCache.java`**: Two-layer cache (in-memory `ConcurrentHashMap` with epoch shutdown guard + on-disk SHA-256 `.clbin` cache keyed by device/driver/options/source with LRU touch & pruning).
- **`OpenCLBackend.java`**: Added `crDivideApplied()`, `nvOptLevelFlag()`, optional `-Dsuperchunk.gpu.allowCpuDevice=true`, and `CLProgramCache.clearMemory()` hook on shutdown.
- **`Mc1122KernelSource.java`**: Classpath loader concatenating `mc1122_noise.cl` + `mc1122_overworld.cl`.
- **`Mc1122OverworldParams.java`**: Pure-Java `Settings` (Default / Amplified) and `OctaveTables.fromWorldSeed(long)` matching vanilla `ChunkGeneratorOverworld`'s exact `Random(seed)` consumption order (including `surfaceNoise` 4 simplex + `scaleNoise` 10 octaves before `depthNoise`).
- **`Mc1122CpuReference.java`**: Pure-Java bit-exact reference implementation (oracle + zero-dependency CPU fallback).
- **`GpuTerrainBatcher.java`**: K-chunk OpenCL batch dispatcher with one-time world noise upload and transparent fallback to `Mc1122CpuReference` on missing/failing OpenCL devices.
- **`Mc1122NoiseParity.java`**: Automated parity verification harness supporting both live OpenCL execution (`verifyOpenCL`) and exact-`.cl` host-C execution (`verifyClSourceViaHostC`, compiling the unmodified `.cl` resources via `gcc -O2 -ffp-contract=off`).

---

## 2. Verification Results

Executed via Gradle (`./gradlew test --no-daemon`, JDK 25 Gradle host + JDK 21 compile/test toolchain):

| Test Suite | Tests | Passed | Failed | Skipped |
|---|---:|---:|---:|---:|
| `CLProgramCacheTest` | 3 | 3 | 0 | 0 |
| `Mc1122OverworldParityTest` | 6 | 6 | 0 | 0 |
| `FastRandomTest` | 1 | 1 | 0 | 0 |
| `PlainBufferedOutputStreamTest` | 1 | 1 | 0 | 0 |
| `SuperChunkConfigTest` | 2 | 2 | 0 | 0 |
| **Total** | **13** | **13** | **0** | **0** |

### Bit-Exact fp64 Parity Measurements
1. **Real Minecraft 1.12.2 Vanilla Oracle (`cpuReferenceMatchesRealVanillaNoiseGeneratorOctavesBitForBit`)**:
   - Compared `Mc1122CpuReference` directly against compiled vanilla `net.minecraft.world.gen.NoiseGeneratorOctaves` (`depthNoise`, `mainPerlinNoise`, `minLimitPerlinNoise`, `maxLimitPerlinNoise`) at chunk coords `(0,0)`, `(-3,7)`, `(100037,-250501)`.
   - Result: **0 bit differences (`Double.doubleToRawLongBits`) across all 4 generators**.
2. **Exact `.cl` Kernels — Default Overworld (256 chunks, seed `-4172144997902289642`)**:
   - Heightmap samples: **211,200 doubles** → **`bitDiffs = 0`**, **`maxAbsDiff = 0.000e+00`**
   - Blocks: **16,777,216 blocks** → **`diffs = 0`**
   - Timing (VM single-threaded C vs Java): CPU `370.0 ms`, kernel `455.8 ms`
3. **Exact `.cl` Kernels — Amplified Overworld (128 chunks, seed `223195403522338`)**:
   - Heightmap samples: **105,600 doubles** → **`bitDiffs = 0`**, **`maxAbsDiff = 0.000e+00`**
   - Blocks: **8,388,608 blocks** → **`diffs = 0`**
   - Timing (VM single-threaded C vs Java): CPU `294.1 ms`, kernel `147.9 ms`
4. **Combined Total Verified**: **384 chunks / 316,800 fp64 heightmap samples (0 ULP) / 25,165,824 blocks (0 diffs)**.
5. **Graceful Fallback (`liveOpenCLParityIfDevicePresent`, `batcherCpuFallbackMatchesReferenceBitForBit`)**:
   - On this headless VM (no GPU ICD in `/etc/OpenCL/vendors`), `OpenCLBackend.init()` degraded cleanly to `isAvailable() == false` and `GpuTerrainBatcher` fell back to `Mc1122CpuReference` with 0 exceptions and 0 block diffs.

---

## 3. Remaining Items (Next Phase / GPU Host)
- Execute `Mc1122NoiseParity.verifyOpenCL` on a GPU-equipped host (e.g., RTX 3070 / PC fixture) with LWJGL Linux/Windows natives to measure real OpenCL driver JIT time, `CLProgramCache` disk binary hit rate, and GPU vs CPU throughput (cps).
- Wire `GpuTerrainBatcher` into `ChunkGeneratorOverworld` via Mixin once Phase 1A/1B worldgen & prefetch hooks land.
