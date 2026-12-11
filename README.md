# SuperChunk 1.12.2 (`superchunk-1122`)

High-throughput chunk generation and OpenCL GPU terrain offload for **Minecraft 1.12.2 (Cleanroom Loader)**.

Ported and adapted from [TheProKnightGamer/SuperChunk](https://github.com/TheProKnightGamer/SuperChunk) (NeoForge 1.21.1, LGPL-3.0-only) for 1.12.2's two-phase chunk generation architecture.

## Requirements
- Minecraft **1.12.2** with **Cleanroom Loader** (Java 21+, LWJGL 3.4.1, MixinBooter 10.5)
- Optional: OpenCL-capable GPU driver with `cl_khr_fp64` for bit-exact GPU terrain offload (`gpu.enabled=true` in `config/superchunk.properties`; falls back cleanly to CPU when unavailable)

## Configuration
Settings live in `config/superchunk.properties`, generated with defaults on first launch.

- `worldgen.threads=auto` is the generated default: on every launch, `auto` resolves to `max(1, min(8, cpus-1))` for the current machine, so the value tracks the hardware instead of freezing the generating machine's CPU count. Matching ignores case and surrounding whitespace.
- A numeric `worldgen.threads` pins the worker count (clamped to 1–64). Setting it back to `auto` restores the dynamic default.
- One-time v3 migration: in a pre-v3 file (`config.version < 3`), a numeric `worldgen.threads` equal to the current dynamic default is rewritten once to `auto` — effect-preserving today, unfreezing the same-machine case — while any other number is treated as an intentional pin and left unchanged. Either way the file is stamped `config.version=3`, and afterwards an explicit number equal to the default is respected as a pin. Do not remove the `config.version` marker.

## Building & Testing
```bash
./gradlew compileJava test
./gradlew shadowJar
```

## Architecture & Roadmap
See `../PLAN.md` for the full upstream audit, 1.12.2 portability matrix, and phased implementation plan (Phase 0–3).

## License
GNU Lesser General Public License v3.0 only (`LICENSE`). See `NOTICE` for upstream attributions.
