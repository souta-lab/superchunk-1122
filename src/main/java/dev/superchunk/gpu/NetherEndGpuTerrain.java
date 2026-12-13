package dev.superchunk.gpu;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.worldgen.FastChunkBuilder;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.NoiseGeneratorImproved;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static dev.superchunk.gpu.Mc1122OverworldParams.PRIMER_SIZE;
import static dev.superchunk.gpu.Mc1122OverworldParams.TOTAL_OCTAVES;

/**
 * Production bridge from the Nether/End generator mixins to
 * {@link NetherEndGpuBatcher}, following the Overworld bridge pattern
 * ({@link OverworldGpuTerrain}): synchronous callers accumulate into a
 * micro-batch queue, the caller that fills the batch (or whose accumulation
 * window expires) dispatches one {@code generateBatch} for everyone, and any
 * prerequisite failure returns {@code false} so vanilla CPU generation runs
 * unchanged.
 *
 * <p>Vanilla semantics preserved on the GPU path:
 * <ul>
 *   <li>The generator's shared {@code buffer} field receives the GPU density
 *       grid, exactly as vanilla {@code getHeights} would have filled it.</li>
 *   <li>Primer cells in y=0..127 are fully overwritten (vanilla writes every
 *       one of them, including the null/air state); y=128..255 are left
 *       untouched, as vanilla leaves them.</li>
 *   <li>Only the exact vanilla generator classes with exact vanilla noise
 *       classes are routed; subclasses (e.g. Forge InitNoiseGensEvent
 *       replacements) stay on the CPU path.</li>
 * </ul>
 */
public final class NetherEndGpuTerrain {

    private static final Object BATCH_LOCK = new Object();
    private static final ArrayDeque<Pending> pendingHell = new ArrayDeque<>();
    private static final ArrayDeque<Pending> pendingEnd = new ArrayDeque<>();
    private static long firstHellQueuedNanos;
    private static long firstEndQueuedNanos;

    private static ChunkGeneratorHell hellOwner;
    private static World hellWorld;
    private static NetherEndGpuBatcher hellBatcher;
    private static NoiseGeneratorOctaves[] hellSources;
    private static boolean hellDispatched;

    private static ChunkGeneratorEnd endOwner;
    private static World endWorld;
    private static NetherEndGpuBatcher endBatcher;
    private static NoiseGeneratorOctaves[] endSources;
    private static boolean endDispatched;

    private static boolean disabled;

    private static final class Pending {
        final int x;
        final int z;
        final char[] data;
        final double[] bias;
        final int lavaLevel;
        final char solidId;
        final char fluidId;
        final char emptyId;
        double[] density;
        boolean done;
        boolean success;

        Pending(int x, int z, char[] data, double[] bias, int lavaLevel,
                char solidId, char fluidId, char emptyId) {
            this.x = x;
            this.z = z;
            this.data = data;
            this.bias = bias;
            this.lavaLevel = lavaLevel;
            this.solidId = solidId;
            this.fluidId = fluidId;
            this.emptyId = emptyId;
        }
    }

    private NetherEndGpuTerrain() {
    }

    // ------------------------------------------------------------------ Hell

    public static boolean tryGenerateHell(ChunkGeneratorHell generator, int x, int z, ChunkPrimer primer) {
        if (!gpuPathEnabled() || generator.getClass() != ChunkGeneratorHell.class
                || primer == null || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        Pending request;
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            try {
                if (!ensureHellBatcherLocked(generator)) return false;
                char[] data = FastChunkBuilder.primerData(primer);
                if (data == null) return false;
                World world = (World) HellFields.WORLD.get(generator);
                int lavaLevel = world.getSeaLevel() / 2 + 1;
                int solidId = Block.BLOCK_STATE_IDS.get(Blocks.NETHERRACK.getDefaultState());
                int fluidId = Block.BLOCK_STATE_IDS.get(Blocks.LAVA.getDefaultState());
                if (!validId(solidId) || !validId(fluidId)) return false;
                // Vanilla writes the null state through ChunkPrimer.setBlockState,
                // which stores (char) BLOCK_STATE_IDS.get(null) — the 0xFFFF
                // sentinel in practice, NOT air id 0. The kernel must reproduce
                // that exact value for primer equality.
                int emptyId = Block.BLOCK_STATE_IDS.get(null);
                request = new Pending(x, z, data, netherBias(), lavaLevel,
                        (char) solidId, (char) fluidId, (char) emptyId);
                request = enqueueLocked(pendingHell, request, false);
                if (request == null) return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                closeHellLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("Nether GPU integration disabled for this server", e);
                return false;
            }
        }
        if (!request.success) return false;
        try {
            HellFields.BUFFER.set(generator, request.density);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
        return true;
    }

    /** The 17 vertical bias values of vanilla {@code ChunkGeneratorHell.getHeights}. */
    static double[] netherBias() {
        int height = NetherEndGpuBatcher.NETHER_HEIGHT;
        double[] bias = new double[height];
        for (int j = 0; j < height; j++) {
            bias[j] = Math.cos(j * Math.PI * 6.0 / height) * 2.0;
            double d2 = j;
            if (j > height / 2) {
                d2 = height - 1 - j;
            }
            if (d2 < 4.0) {
                d2 = 4.0 - d2;
                bias[j] -= d2 * d2 * d2 * 10.0;
            }
        }
        return bias;
    }

    private static boolean ensureHellBatcherLocked(ChunkGeneratorHell generator)
            throws ReflectiveOperationException {
        NoiseGeneratorOctaves[] sources = {
                (NoiseGeneratorOctaves) HellFields.LOWER.get(generator),
                (NoiseGeneratorOctaves) HellFields.UPPER.get(generator),
                (NoiseGeneratorOctaves) HellFields.MAIN.get(generator)};
        // A generator switch or a replaced noise source (e.g. Forge
        // InitNoiseGensEvent) invalidates the captured tables, mirroring the
        // Overworld bridge's depth-source check.
        if (hellOwner != generator || !sameSources(hellSources, sources)) {
            flushLocked(pendingHell, hellBatcher, false);
            closeHellLocked();
            hellWorld = (World) HellFields.WORLD.get(generator);
            hellOwner = generator;
            hellSources = sources;
            OctaveTables tables = captureTables(sources[0], sources[1], sources[2]);
            hellBatcher = tables == null ? null : new NetherEndGpuBatcher(tables);
        }
        return hellBatcher != null && hellBatcher.isGpuReady();
    }

    private static void closeHellLocked() {
        failPendingLocked(pendingHell);
        if (hellBatcher != null) hellBatcher.close();
        hellBatcher = null;
        hellOwner = null;
        hellWorld = null;
        hellSources = null;
        hellDispatched = false;
    }

    // ------------------------------------------------------------------- End

    public static boolean tryGenerateEnd(ChunkGeneratorEnd generator, int x, int z, ChunkPrimer primer) {
        if (!gpuPathEnabled() || generator.getClass() != ChunkGeneratorEnd.class
                || primer == null || primer.getClass() != ChunkPrimer.class) {
            return false;
        }
        Pending request;
        synchronized (BATCH_LOCK) {
            if (disabled || !VkComputeBackend.isAvailable()) return false;
            try {
                if (!ensureEndBatcherLocked(generator)) return false;
                char[] data = FastChunkBuilder.primerData(primer);
                if (data == null) return false;
                int solidId = Block.BLOCK_STATE_IDS.get(Blocks.END_STONE.getDefaultState());
                int emptyId = Block.BLOCK_STATE_IDS.get(Blocks.AIR.getDefaultState());
                if (!validId(solidId) || emptyId < 0 || emptyId > Character.MAX_VALUE) return false;
                request = new Pending(x, z, data, islandBias(generator, x, z), 0,
                        (char) solidId, (char) 0, (char) emptyId);
                request = enqueueLocked(pendingEnd, request, true);
                if (request == null) return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                closeEndLocked();
                disabled = true;
                VkComputeBackend.LOGGER.warn("End GPU integration disabled for this server", e);
                return false;
            }
        }
        if (!request.success) return false;
        try {
            EndFields.BUFFER.set(generator, request.density);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
        return true;
    }

    /**
     * The nine per-column island heights the End kernel consumes, in the
     * x-major (gx, gz) order of {@code getIslandHeightValue(chunkX, chunkZ, gx, gz)}
     * calls vanilla's {@code getHeights} makes. Computed through the live
     * generator method so the {@code EndIslandCache} mixin applies unchanged.
     */
    static double[] islandBias(ChunkGeneratorEnd generator, int x, int z)
            throws ReflectiveOperationException {
        int side = NetherEndGpuBatcher.END_SIDE;
        double[] bias = new double[side * side];
        Method island = EndFields.ISLAND_HEIGHT;
        for (int gx = 0; gx < side; gx++) {
            for (int gz = 0; gz < side; gz++) {
                bias[gx * side + gz] = (float) island.invoke(generator, x, z, gx, gz);
            }
        }
        return bias;
    }

    private static boolean ensureEndBatcherLocked(ChunkGeneratorEnd generator)
            throws ReflectiveOperationException {
        NoiseGeneratorOctaves[] sources = {
                (NoiseGeneratorOctaves) EndFields.LOWER.get(generator),
                (NoiseGeneratorOctaves) EndFields.UPPER.get(generator),
                (NoiseGeneratorOctaves) EndFields.MAIN.get(generator)};
        if (endOwner != generator || !sameSources(endSources, sources)) {
            flushLocked(pendingEnd, endBatcher, true);
            closeEndLocked();
            endWorld = (World) EndFields.WORLD.get(generator);
            endOwner = generator;
            endSources = sources;
            OctaveTables tables = captureTables(sources[0], sources[1], sources[2]);
            endBatcher = tables == null ? null : new NetherEndGpuBatcher(tables);
        }
        return endBatcher != null && endBatcher.isGpuReady();
    }

    private static boolean sameSources(NoiseGeneratorOctaves[] a, NoiseGeneratorOctaves[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) return false;
        }
        return true;
    }

    private static void closeEndLocked() {
        failPendingLocked(pendingEnd);
        if (endBatcher != null) endBatcher.close();
        endBatcher = null;
        endOwner = null;
        endWorld = null;
        endSources = null;
        endDispatched = false;
    }

    // ---------------------------------------------------------------- shared

    private static boolean gpuPathEnabled() {
        return SuperChunkMod.config().gpuConfig().enabled()
                && VkComputeBackend.isAvailable() && VkComputeBackend.isFp64();
    }

    private static boolean validId(int id) {
        return id > 0 && id <= Character.MAX_VALUE;
    }

    /**
     * Queues {@code request} and waits for its batch, following the Overworld
     * micro-batch shape: the caller that fills the batch dispatches at once,
     * otherwise the last waiter dispatches on window expiry (a lone caller
     * still dispatches at K=1; the synchronous primer contract wins over the
     * K&gt;=2 efficiency threshold). Caller holds BATCH_LOCK.
     */
    private static Pending enqueueLocked(ArrayDeque<Pending> queue, Pending request, boolean end)
            throws InterruptedException {
        if (queue.isEmpty()) {
            if (end) firstEndQueuedNanos = System.nanoTime();
            else firstHellQueuedNanos = System.nanoTime();
        }
        queue.add(request);
        GpuConfig gpu = SuperChunkMod.config().gpuConfig();
        int limit = Math.max(GpuTerrainBatcher.MIN_EFFICIENT_BATCH_CHUNKS,
                Math.min(gpu.batchLimit(), 128));
        if (queue.size() >= limit) {
            flushLocked(queue, end ? endBatcher : hellBatcher, end);
        } else {
            long first = end ? firstEndQueuedNanos : firstHellQueuedNanos;
            long deadline = first + Math.max(0, gpu.batchWindowMicros()) * 1_000L;
            while (!request.done) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    flushLocked(queue, end ? endBatcher : hellBatcher, end);
                    break;
                }
                BATCH_LOCK.wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            }
        }
        return request;
    }

    /** Dispatches every queued chunk of one dimension as one generateBatch. Caller holds BATCH_LOCK. */
    private static void flushLocked(ArrayDeque<Pending> queue, NetherEndGpuBatcher batcher, boolean end) {
        if (queue.isEmpty()) {
            return;
        }
        if (batcher == null) {
            failPendingLocked(queue);
            return;
        }
        List<Pending> batch = new ArrayList<>(queue);
        queue.clear();
        int n = batch.size();
        int[] coords = new int[n * 2];
        int biasPerChunk = end ? NetherEndGpuBatcher.END_SIDE * NetherEndGpuBatcher.END_SIDE : 0;
        double[] bias = end ? new double[n * biasPerChunk] : batch.get(0).bias;
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            coords[c * 2] = p.x;
            coords[c * 2 + 1] = p.z;
            if (end) {
                System.arraycopy(p.bias, 0, bias, c * biasPerChunk, biasPerChunk);
            }
        }
        Pending first = batch.get(0);
        NetherEndGpuBatcher.BatchResult result;
        try {
            result = batcher.tryGenerateGpuBatch(coords, end, bias, first.lavaLevel,
                    first.solidId, first.fluidId, first.emptyId);
        } catch (RuntimeException | LinkageError e) {
            VkComputeBackend.LOGGER.warn("Nether/End GPU batch dispatch failed ({} chunks, end={})",
                    n, end, e);
            result = null;
        }
        int densitySize = end ? NetherEndGpuBatcher.END_SIDE * NetherEndGpuBatcher.END_SIDE
                * NetherEndGpuBatcher.END_HEIGHT
                : NetherEndGpuBatcher.NETHER_SIDE * NetherEndGpuBatcher.NETHER_SIDE
                * NetherEndGpuBatcher.NETHER_HEIGHT;
        for (int c = 0; c < n; c++) {
            Pending p = batch.get(c);
            if (result != null) {
                p.density = new double[densitySize];
                System.arraycopy(result.densities(), c * densitySize, p.density, 0, densitySize);
                applyPrimer(result.primers(), c * PRIMER_SIZE, p.data);
                p.success = true;
            }
            p.done = true;
        }
        if (result != null) {
            if (end && !endDispatched) {
                endDispatched = true;
                VkComputeBackend.LOGGER.info(
                        "End fp64 Vulkan terrain generation active (batched, {} chunks)", n);
            } else if (!end && !hellDispatched) {
                hellDispatched = true;
                VkComputeBackend.LOGGER.info(
                        "Nether fp64 Vulkan terrain generation active (batched, {} chunks)", n);
            }
        }
        BATCH_LOCK.notifyAll();
    }

    private static void failPendingLocked(ArrayDeque<Pending> queue) {
        for (Pending p : queue) {
            p.done = true;
            p.success = false;
        }
        queue.clear();
        BATCH_LOCK.notifyAll();
    }

    /**
     * Vanilla Hell/End terrain writes every primer cell in y=0..127 (terrain,
     * fluid, or the null/air state) and never touches y=128..255, so the GPU
     * slice is copied in full for the lower half and ignored above it — unlike
     * the Overworld path, pre-existing lower-half content must NOT survive.
     */
    static void applyPrimer(char[] generated, int offset, char[] destination) {
        for (int i = 0; i < destination.length; i++) {
            if ((i & 0xFF) < 128) {
                destination[i] = generated[offset + i];
            }
        }
    }

    /**
     * Snapshots the first 40 octaves (lower 16, upper 16, main 8) of a
     * generator's noise sources into a full-shape {@link OctaveTables} (the
     * remaining slots stay zero; the Nether/End kernels never read them).
     * Returns null when any source is not the exact vanilla class or has an
     * unexpected octave count, so modded generators stay on the CPU path.
     */
    static OctaveTables captureTables(NoiseGeneratorOctaves lower, NoiseGeneratorOctaves upper,
                                      NoiseGeneratorOctaves main) throws IllegalAccessException {
        byte[] perms = new byte[TOTAL_OCTAVES * 256];
        double[] coords = new double[TOTAL_OCTAVES * 3];
        NoiseGeneratorOctaves[] sources = {lower, upper, main};
        int[] counts = {16, 16, 8};
        int slot = 0;
        for (int i = 0; i < sources.length; i++) {
            NoiseGeneratorOctaves source = sources[i];
            if (source == null || source.getClass() != NoiseGeneratorOctaves.class) return null;
            NoiseGeneratorImproved[] octaves = (NoiseGeneratorImproved[]) SharedFields.OCTAVES.get(source);
            if (octaves.length != counts[i]) return null;
            for (NoiseGeneratorImproved octave : octaves) {
                if (octave == null || octave.getClass() != NoiseGeneratorImproved.class) return null;
                int[] permutation = (int[]) SharedFields.PERMUTATIONS.get(octave);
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
            if (hellWorld == unloaded) closeHellLocked();
            if (endWorld == unloaded) closeEndLocked();
        }
    }

    public static void shutdown() {
        synchronized (BATCH_LOCK) {
            closeHellLocked();
            closeEndLocked();
            disabled = false;
        }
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

    private static final class SharedFields {
        private static final Field OCTAVES = findField(
                NoiseGeneratorOctaves.class, "generatorCollection", "field_76307_a");
        private static final Field PERMUTATIONS = findField(
                NoiseGeneratorImproved.class, "permutations", "field_76312_d");
    }

    private static final class HellFields {
        private static final Field WORLD = findField(ChunkGeneratorHell.class, "world", "field_185952_n");
        private static final Field BUFFER = findField(ChunkGeneratorHell.class, "buffer", "field_185956_t");
        private static final Field LOWER = findField(ChunkGeneratorHell.class, "lperlinNoise1", "field_185957_u");
        private static final Field UPPER = findField(ChunkGeneratorHell.class, "lperlinNoise2", "field_185958_v");
        private static final Field MAIN = findField(ChunkGeneratorHell.class, "perlinNoise1", "field_185959_w");
    }

    private static final class EndFields {
        private static final Field WORLD = findField(ChunkGeneratorEnd.class, "world", "field_73230_p");
        private static final Field BUFFER = findField(ChunkGeneratorEnd.class, "buffer", "field_185974_p");
        private static final Field LOWER = findField(ChunkGeneratorEnd.class, "lperlinNoise1", "field_185969_i");
        private static final Field UPPER = findField(ChunkGeneratorEnd.class, "lperlinNoise2", "field_185970_j");
        private static final Field MAIN = findField(ChunkGeneratorEnd.class, "perlinNoise1", "field_185971_k");
        private static final Method ISLAND_HEIGHT = islandHeightMethod();

        private static Method islandHeightMethod() {
            try {
                Method method;
                try {
                    method = ChunkGeneratorEnd.class.getDeclaredMethod(
                            "getIslandHeightValue", int.class, int.class, int.class, int.class);
                } catch (NoSuchMethodException missingMcp) {
                    method = ChunkGeneratorEnd.class.getDeclaredMethod(
                            "func_185960_a", int.class, int.class, int.class, int.class);
                }
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing ChunkGeneratorEnd.getIslandHeightValue", e);
            }
        }
    }
}
