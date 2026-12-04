# SuperChunk 1.12.2 (`superchunk-1122`)

High-throughput chunk generation and OpenCL GPU terrain offload for **Minecraft 1.12.2 (Cleanroom Loader)**.

Ported and adapted from [TheProKnightGamer/SuperChunk](https://github.com/TheProKnightGamer/SuperChunk) (NeoForge 1.21.1, LGPL-3.0-only) for 1.12.2's two-phase chunk generation architecture.

## Requirements
- Minecraft **1.12.2** with **Cleanroom Loader** (Java 21+, LWJGL 3.4.1, MixinBooter 10.5)
- Optional: OpenCL-capable GPU driver with `cl_khr_fp64` for bit-exact GPU terrain offload (`gpu.enabled=true` in `config/superchunk.properties`; falls back cleanly to CPU when unavailable)

## Building & Testing
```bash
./gradlew compileJava test
./gradlew shadowJar
```

## Architecture & Roadmap
See `../PLAN.md` for the full upstream audit, 1.12.2 portability matrix, and phased implementation plan (Phase 0–3).

## License
GNU Lesser General Public License v3.0 only (`LICENSE`). See `NOTICE` for upstream attributions.
