package dev.superchunk.gpu;

import dev.superchunk.SuperChunkDiag;
import dev.superchunk.SuperChunkMod;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.superchunk.gpu.Mc1122OverworldParams.BIOME_GRID_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.HEIGHTMAP_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.PRIMER_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.TOTAL_OCTAVES;

/** Owns one Overworld GPU batcher for the active generator. */
public final class OverworldGpuTerrain {

    private static ChunkGeneratorOverworld owner;
    private static World world;
    private static NoiseGeneratorOctaves depthSource;
    private static GpuTerrainBatcher batcher;
    private static boolean disabled;
    private static boolean dispatched;

    // Phase 2C batching queue (docs/SUPERCHUNK-PHASE2B-GPU7-PC-2026-12-05.md):
    // setBlocksInChunk is synchronous, so callers accumulate here and the caller
    // that fills the batch (or whose wait expires the window) dispatches one
    // generateBatch for everyone. A K=1 dispatch measured slower than vanilla
    // (2.442 ms vs 1.710 ms/chunk); K=2 first wins and K=32 is optimal, hence
    // GpuConfig batchLimit=32 / batchWindowMicros=500 as the accumulation shape.
    private static final Object BATCH_LOCK = new Object();

    // Set by the mixin wiring while the calling thread holds the generator
    // genLock. Under that lock no other caller can reach the collector, so a
    // lone request can never grow past K=1: waiting out the accumulation
    // window and then dispatching at K=1 (2.442 ms vs vanilla 1.710 ms/chunk,
    // q-superchunk-port-0012 fixed point) is pure loss. q-superchunk-port-0073
    // bypasses straight to vanilla CPU in that shape.
    private static final ThreadLocal<Boolean> GEN_LOCK_HELD = new ThreadLocal<>();

    public static void setGenLockHeld(boolean held) {
        if (held) GEN_LOCK_HELD.set(Boolean.TRUE);
        else GEN_LOCK_HELD.remove();
    }

    static boolean genLockHeld() {
        return Boolean.TRUE.equals(GEN_LOCK_HELD.get());
    }

    /** K=1 bypass decision: dispatch only at/above the efficient batch size. */
    static boolean shouldBypassK1(int pendingSize) {
        return pendingSize < GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS;
    }
    private static final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private static long firstQueuedNanos;

    // Batch prefetch session store (design SUPERCHUNK-BATCHDESIGN-0035 §1.1-1.2):
    // batchPrefetchTerrain writes one entry per position and the matching
    // generateChunk -> tryGenerate call consumes it at the head of the next
    // visit. Entries are only ever written and consumed while the caller
    // holds the generator genLock (the mixin wiring owns that), so no other
    // thread can observe, steal or double-consume them; closeLocked and
    // clearPrecomputed drop any leftovers from an aborted session.
    private static final Map<Long, Precomputed> precomputed = new HashMap<>();

    private static final class Precomputed {
        final ChunkGeneratorOverworld generator;
        final double[] heightMap;
        final char[] primer;

        Precomputed(ChunkGeneratorOverworld generator, double[] heightMap, char[] primer) {
            this.generator = generator;
            this.heightMap = heightMap;
            this.primer = primer;
        }
    }

    static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFF_FFFFL);
    }

    private static final class Pending {
        final int x;
        final int z;
        final char[] data;
        final double[] heightMap;
        final float[] baseHeights;
        final float[] variations;
        final char stoneId;
        final char oceanId;
        boolean done;
        boolean success;

        Pending(int x, int z, char[] data, double[] heightMap, float[] baseHeights,
                float[] variations, char stoneId, char oceanId) {
            this.x = x;
            this.z = z;
            this.data = data;
            this.heightMap = heightMap;
            this.baseHeights = baseHeights;
            this.variations = variations;
            this.stoneId = stoneId;
            this.oceanId = oceanId;
        }
    }

    private OverworldGpuTerrain() {
    }

    public static boolean tryGenerate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        // Precomputed consumption comes first (design §1.1 phase C): a batch
        // prefetch session already paid for this chunk, so apply its slices
        // instead of re-dispatching through the micro-batch collector.
        if (primer != null && primer.getClass() == ChunkPrimer.class
                && consumePrecomputed(generator, x, z, primer)) {
            return true;
        }
        if (!SuperChunkMod.config().gpuConfig().enabled() || !VkComputeBackend.isAvailable()
                || !VkComputeBackend.isFp64() || generator.getClass() != ChunkGeneratorOverworld.class
                || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        return generate(generator, x, z, primer);
    }

    /**
     * Applies and removes the precomputed slices for (x, z), if a batch
     * prefetch session stored them for this exact generator. The heightMap
     * slice replaces the generator's shared heightMap contents (vanilla's
     * interpolation step, the only reader, is cancelled by the mixin) and
     * the primer slice goes through the same applyPrimer as a live batch.
     */
    private static boolean consumePrecomputed(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        synchronized (BATCH_LOCK) {
            Precomputed pre = precomputed.remove(chunkKey(x, z));
            if (pre == null || pre.generator != generator) return false;
            char[] data = FastChunkBuilder.primerData(primer);
            if (data == null) return false;
            try {
                double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
                System.arraycopy(pre.heightMap, 0, heightMap, 0,
                        Math.min(HEIGHTMAP_SIZE, heightMap.length));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return false;
            }
            applyPrimer(pre.primer, data);
            return true;
        }
    }

    /** Drops every unconsumed precomputed entry (aborted batch session). */
    public static void clearPrecomputed() {
        synchronized (BATCH_LOCK) {
            precomputed.clear();
        }
    }

    static int precomputedSize() {
        synchronized (BATCH_LOCK) {
            return precomputed.size();
        }
    }

    private static boolean generate(ChunkGeneratorOverworld generator, int x, int z, ChunkPrimer primer) {
        Pending request;
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            if (genLockHeld() && pending.isEmpty()) {
                // Nobody can join under genLock: this would be a K=1 dispatch
                // after a full window wait. Vanilla CPU wins; skip both.
                long count = SuperChunkDiag.K1_BYPASS_IMMEDIATE.incrementAndGet();
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("k1bypass kind=immediate count={} thread={}",
                            count, Thread.currentThread().getName());
                }
                return false;
            }

            try {
                if (!ensureBatcherLocked(generator)) return false;

                char[] data = FastChunkBuilder.primerData(primer);
                if (data == null) return false;
                Biome[] biomes = (Biome[]) Fields.BIOMES.get(generator);
                float[] baseHeights = new float[BIOME_GRID_SIZE];
                float[] variations = new float[BIOME_GRID_SIZE];
                extractBiomeHeights(biomes, baseHeights, variations);

                IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
                int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
                int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
                if (stoneId <= 0 || stoneId > Character.MAX_VALUE || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                    return false;
                }
                double[] heightMap = (double[]) Fields.HEIGHT_MAP.get(generator);
                request = new Pending(x, z, data, heightMap, baseHeights, variations,
                        (char) stoneId, (char) oceanId);
                if (pending.isEmpty()) firstQueuedNanos = System.nanoTime();
                pending.add(request);

                GpuConfig gpu = SuperChunkMod.config().gpuConfig();
                int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                        Math.min(gpu.batchLimit(), 128));
                if (pending.size() >= limit || (genLockHeld() && !shouldBypassK1(pending.size()))) {
                    // Under genLock no further caller can join, so a batch that
                    // already reached K>=2 flushes now instead of at expiry.
                    flushLocked();
                } else {
                    // Wait out the accumulation window; the last waiter (or a
                    // later caller filling the batch) dispatches for everyone.
                    // On expiry with K<2 flushLocked bypasses to vanilla CPU
                    // (q-0073): returning success=false keeps the synchronous
                    // primer contract, vanilla just generates it instead.
                    long deadline = firstQueuedNanos + Math.max(0, gpu.batchWindowMicros()) * 1_000L;
                    while (!request.done) {
                        long remaining = deadline - System.nanoTime();
                        if (remaining <= 0) {
                            flushLocked();
                            break;
                        }
                        BATCH_LOCK.wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                closeLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("Overworld GPU integration disabled for this server", e);
                return false;
            }
        }
        return request.success;
    }

    /**
     * Makes the batcher ready for {@code generator}, switching generators if
     * needed. Caller holds BATCH_LOCK. Queued chunks are never carried across
     * a generator switch: they are flushed with the old batcher before it is
     * closed. Returns true only when a GPU-ready batcher is in place.
     */
    private static boolean ensureBatcherLocked(ChunkGeneratorOverworld generator) throws IllegalAccessException {
        NoiseGeneratorOctaves depth = (NoiseGeneratorOctaves) Fields.DEPTH.get(generator);
        if (owner != generator || depthSource != depth) {
            flushLocked();
            closeLocked();
            world = (World) Fields.WORLD.get(generator);
            owner = generator;
            depthSource = depth;
            batcher = createBatcher(generator, depth);
        }
        return batcher != null && batcher.isGpuReady();
    }

    /** Extracts the generateBatch biome inputs from a filled 10x10 biome grid. */
    static void extractBiomeHeights(Biome[] biomes, float[] baseHeights, float[] variations) {
        for (int i = 0; i < BIOME_GRID_SIZE; i++) {
            baseHeights[i] = biomes[i].getBaseHeight();
            variations[i] = biomes[i].getHeightVariation();
        }
    }

    /**
     * Phase A capture (design §1.1): re-runs vanilla's deterministic biome
     * grid query into a private array — the same call setBlocksInChunk makes
     * into the generator's shared field (x*4-2, z*4-2, 10x10) — and extracts
     * the baseHeights/variations pair from it. Returns {baseHeights, variations}.
     */
    static float[][] captureBiomeGrid(BiomeProvider provider, int x, int z) {
        Biome[] biomes = provider.getBiomesForGeneration(
                new Biome[BIOME_GRID_SIZE], x * 4 - 2, z * 4 - 2, 10, 10);
        float[] baseHeights = new float[BIOME_GRID_SIZE];
        float[] variations = new float[BIOME_GRID_SIZE];
        extractBiomeHeights(biomes, baseHeights, variations);
        return new float[][]{baseHeights, variations};
    }

    /**
     * Batch prefetch session (design §1.1 A+B): captures the biome grid for
     * every position, dispatches ONE generateBatch for all of them and stores
     * the per-position slices as precomputed entries for tryGenerate to
     * consume when the caller walks the positions through generateChunk
     * (phase C, owned by the mixin wiring under the same genLock hold).
     * Returns false — storing nothing — when any prerequisite fails, so the
     * caller falls back to the existing per-position path for every position.
     * Caller must hold the generator genLock (not BATCH_LOCK).
     */
    public static boolean batchPrefetchTerrain(ChunkGeneratorOverworld generator, List<int[]> positions) {
        if (positions == null || positions.size() < GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS
                || generator.getClass() != ChunkGeneratorOverworld.class
                || !SuperChunkMod.config().gpuConfig().enabled()
                || !VkComputeBackend.isFp64()) {
            return false;
        }
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            try {
                if (!ensureBatcherLocked(generator)) return false;

                GpuConfig gpu = SuperChunkMod.config().gpuConfig();
                int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                        Math.min(gpu.batchLimit(), 128));
                int n = Math.min(positions.size(), limit);

                int stoneId = Block.BLOCK_STATE_IDS.get(Blocks.STONE.getDefaultState());
                IBlockState ocean = (IBlockState) Fields.OCEAN.get(generator);
                int oceanId = Block.BLOCK_STATE_IDS.get(ocean);
                if (stoneId <= 0 || stoneId > Character.MAX_VALUE
                        || oceanId <= 0 || oceanId > Character.MAX_VALUE) {
                    return false;
                }

                long phaseAStart = System.nanoTime();
                BiomeProvider provider = world.getBiomeProvider();
                int[] coords = new int[n * 2];
                float[] baseHeights = new float[n * BIOME_GRID_SIZE];
                float[] variations = new float[n * BIOME_GRID_SIZE];
                for (int c = 0; c < n; c++) {
                    int[] pos = positions.get(c);
                    coords[c * 2] = pos[0];
                    coords[c * 2 + 1] = pos[1];
                    float[][] captured = captureBiomeGrid(provider, pos[0], pos[1]);
                    System.arraycopy(captured[0], 0, baseHeights, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
                    System.arraycopy(captured[1], 0, variations, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
                }

                long phaseBStart = System.nanoTime();
                GpuTerrainBatcher.BatchResult result =
                        dispatchLocked(coords, baseHeights, variations, (char) stoneId, (char) oceanId);
                long storeStart = System.nanoTime();
                if (result == null) return false;

                for (int c = 0; c < n; c++) {
                    int[] pos = positions.get(c);
                    double[] heightMap = Arrays.copyOfRange(result.heightMaps(),
                            c * HEIGHTMAP_SIZE, (c + 1) * HEIGHTMAP_SIZE);
                    char[] primerSlice = Arrays.copyOfRange(result.primers(),
                            c * PRIMER_SIZE, (c + 1) * PRIMER_SIZE);
                    precomputed.put(chunkKey(pos[0], pos[1]),
                            new Precomputed(generator, heightMap, primerSlice));
                }
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("batchphases K={} A_us={} B_us={} store_us={} thread={}",
                            n, (phaseBStart - phaseAStart) / 1_000L,
                            (storeStart - phaseBStart) / 1_000L,
                            SuperChunkDiag.usSince(storeStart),
                            Thread.currentThread().getName());
                }
                if (!dispatched) {
                    dispatched = true;
                    VkComputeBackend.LOGGER.info(
                            "Overworld fp64 Vulkan terrain generation active (batch prefetch, {} chunks)", n);
                }
                return true;
            } catch (ReflectiveOperationException | LinkageError e) {
                closeLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("Overworld GPU batch prefetch disabled for this server", e);
                return false;
            } catch (RuntimeException e) {
                VkComputeBackend.LOGGER.warn("Overworld GPU batch prefetch failed; falling back per-position", e);
                return false;
            }
        }
    }

    /** One generateBatch call with failure folded to null. Caller holds BATCH_LOCK. */
    private static GpuTerrainBatcher.BatchResult dispatchLocked(int[] coords, float[] baseHeights,
            float[] variations, char stoneId, char oceanId) {
        VkComputeBackend.LOGGER.info("Overworld GPU batch dispatch K={}", coords.length / 2);
        try {
            return batcher.generateBatch(coords, baseHeights, variations, stoneId, oceanId);
        } catch (RuntimeException | LinkageError e) {
            VkComputeBackend.LOGGER.warn("Overworld GPU batch dispatch failed ({} chunks)",
                    coords.length / 2, e);
            return null;
        }
    }

    /** Dispatches every queued chunk as one generateBatch. Caller holds BATCH_LOCK. */
    private static void flushLocked() {
        if (shouldBypassK1(pending.size())) {
            // K=1 (or empty) at flush time: vanilla CPU generates instead of a
            // K=1 GPU dispatch (q-0073). Covers window expiry and generator
            // switch; the genLock immediate path never reaches the queue.
            if (!pending.isEmpty()) {
                long count = SuperChunkDiag.K1_BYPASS_WINDOW.incrementAndGet();
                if (SuperChunkDiag.ENABLED) {
                    SuperChunkDiag.LOGGER.info("k1bypass kind=window count={} thread={}",
                            count, Thread.currentThread().getName());
                }
            }
            failPendingLocked();
            return;
        }
        if (batcher == null) {
            failPendingLocked();
            return;
        }
        List<Pending> batch = new ArrayList<>(pending);
        pending.clear();
        int n = batch.size();
        int[] coords = new int[n * 2];
        float[] baseHeights = new float[n * BIOME_GRID_SIZE];
        float[] variations = new float[n * BIOME_GRID_SIZE];
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            coords[c * 2] = p.x;
            coords[c * 2 + 1] = p.z;
            System.arraycopy(p.baseHeights, 0, baseHeights, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
            System.arraycopy(p.variations, 0, variations, c * BIOME_GRID_SIZE, BIOME_GRID_SIZE);
        }
        long queueWaitUs = SuperChunkDiag.usSince(firstQueuedNanos);
        long phaseBStart = System.nanoTime();
        GpuTerrainBatcher.BatchResult result = dispatchLocked(coords, baseHeights, variations,
                batch.get(0).stoneId, batch.get(0).oceanId);
        if (SuperChunkDiag.ENABLED) {
            SuperChunkDiag.LOGGER.info("collector K={} queueWait_us={} B_us={} thread={}",
                    n, queueWaitUs, SuperChunkDiag.usSince(phaseBStart),
                    Thread.currentThread().getName());
        }
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            if (result != null) {
                int hm = Math.min(HEIGHTMAP_SIZE, p.heightMap.length);
                System.arraycopy(result.heightMaps(), c * HEIGHTMAP_SIZE, p.heightMap, 0, hm);
                applyPrimer(Arrays.copyOfRange(result.primers(),
                        c * PRIMER_SIZE, (c + 1) * PRIMER_SIZE), p.data);
                p.success = true;
            }
            p.done = true;
        }
        if (result != null && !dispatched) {
            dispatched = true;
            VkComputeBackend.LOGGER.info("Overworld fp64 Vulkan terrain generation active (batched, {} chunks)", n);
        }
        BATCH_LOCK.notifyAll();
    }

    private static void failPendingLocked() {
        for (Pending p : pending) {
            p.done = true;
            p.success = false;
        }
        pending.clear();
        BATCH_LOCK.notifyAll();
    }

    // Vanilla only writes stone and ocean. Keep any existing primer data in air positions.
    static void applyPrimer(char[] generated, char[] destination) {
        for (int i = 0; i < destination.length; i++) {
            if (generated[i] != 0) destination[i] = generated[i];
        }
    }

    private static GpuTerrainBatcher createBatcher(ChunkGeneratorOverworld generator, NoiseGeneratorOctaves depth)
            throws IllegalAccessException {
        ChunkGeneratorSettings s = (ChunkGeneratorSettings) Fields.SETTINGS.get(generator);
        if (s == null) return null;
        Settings settings = new Settings(s.coordinateScale, s.heightScale, s.upperLimitScale, s.lowerLimitScale,
                s.depthNoiseScaleX, s.depthNoiseScaleZ, s.mainNoiseScaleX, s.mainNoiseScaleY, s.mainNoiseScaleZ,
                s.baseSize, s.stretchY, s.biomeDepthWeight, s.biomeDepthOffSet, s.biomeScaleWeight, s.biomeScaleOffset,
                s.seaLevel, Fields.TERRAIN_TYPE.get(generator) == WorldType.AMPLIFIED);

        // Snapshot the actual noise sources after Forge's InitNoiseGensEvent.
        // A modded subclass can implement a different algorithm, so it stays on the CPU.
        OctaveTables tables = captureTables(
                (NoiseGeneratorOctaves) Fields.MIN.get(generator), (NoiseGeneratorOctaves) Fields.MAX.get(generator),
                (NoiseGeneratorOctaves) Fields.MAIN.get(generator), depth);
        return tables == null ? null : new GpuTerrainBatcher(tables, settings);
    }

    static OctaveTables captureTables(NoiseGeneratorOctaves min, NoiseGeneratorOctaves max,
                                     NoiseGeneratorOctaves main, NoiseGeneratorOctaves depth) throws IllegalAccessException {
        byte[] perms = new byte[TOTAL_OCTAVES * 256];
        double[] coords = new double[TOTAL_OCTAVES * 3];
        NoiseGeneratorOctaves[] sources = {min, max, main, depth};
        int[] counts = {16, 16, 8, 16};
        int slot = 0;
        for (int i = 0; i < sources.length; i++) {
            NoiseGeneratorOctaves source = sources[i];
            if (source == null || source.getClass() != NoiseGeneratorOctaves.class) return null;
            NoiseGeneratorImproved[] octaves = (NoiseGeneratorImproved[]) Fields.OCTAVES.get(source);
            if (octaves.length != counts[i]) return null;
            for (NoiseGeneratorImproved octave : octaves) {
                if (octave == null || octave.getClass() != NoiseGeneratorImproved.class) return null;
                int[] permutation = (int[]) Fields.PERMUTATIONS.get(octave);
                for (int j = 0; j < 256; j++) {
                    perms[slot * 256 + j] = (byte) permutation[j];
                }
                coords[slot * 3] = octave.xCoord;
                coords[slot * 3 + 1] = octave.yCoord;
                coords[slot * 3 + 2] = octave.zCoord;
                slot++;
            }
        }
        return new OctaveTables(perms, coords);
    }

    public static void unload(World unloaded) {
        synchronized (BATCH_LOCK) {
            if (world == unloaded) closeLocked();
        }
    }

    public static void shutdown() {
        synchronized (BATCH_LOCK) {
            closeLocked();
            disabled = false;
        }
    }

    /** Caller holds BATCH_LOCK. Queued callers fail so vanilla CPU generation proceeds. */
    private static void closeLocked() {
        failPendingLocked();
        precomputed.clear();
        if (batcher != null) batcher.close();
        batcher = null;
        owner = null;
        depthSource = null;
        dispatched = false;
        world = null;
    }

    private static final class Fields {
        private static final Field WORLD = overworld("world", "field_185995_n");
        private static final Field BIOMES = overworld("biomesForGeneration", "field_185981_C");
        private static final Field SETTINGS = overworld("settings", "field_186000_s");
        private static final Field TERRAIN_TYPE = overworld("terrainType", "field_185997_p");
        private static final Field HEIGHT_MAP = overworld("heightMap", "field_185998_q");
        private static final Field OCEAN = overworld("oceanBlock", "field_186001_t");
        private static final Field MIN = overworld("minLimitPerlinNoise", "field_185991_j");
        private static final Field MAX = overworld("maxLimitPerlinNoise", "field_185992_k");
        private static final Field MAIN = overworld("mainPerlinNoise", "field_185993_l");
        private static final Field DEPTH = overworld("depthNoise", "field_185984_c");
        private static final Field OCTAVES = findField(
                NoiseGeneratorOctaves.class, "generatorCollection", "field_76307_a");
        private static final Field PERMUTATIONS = findField(
                NoiseGeneratorImproved.class, "permutations", "field_76312_d");

        private static Field overworld(String mcp, String srg) {
            return findField(ChunkGeneratorOverworld.class, mcp, srg);
        }

        private static Field findField(Class<?> type, String mcp, String srg) {
            try {
                Field field;
                try {
                    field = type.getDeclaredField(mcp);
                } catch (NoSuchFieldException missingMcp) {
                    field = type.getDeclaredField(srg);
                }
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing terrain field " + type.getName() + "." + mcp, e);
            }
        }
    }
}
