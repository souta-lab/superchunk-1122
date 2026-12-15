package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Vulkan-compute Overworld terrain generation (q-superchunk-port-0216):
 * runs the GLSL ports of {@code mc1122_overworld_heightmap} and
 * {@code mc1122_overworld_blocks} on {@link VkComputeBackend} and returns
 * fp64 heightmaps + block primers, so {@link Mc1122NoiseParity} can
 * gate the Vulkan path against {@link Mc1122CpuReference} bit-for-bit.
 * This is the production GPU path behind {@link GpuTerrainBatcher}
 * since the OpenCL retirement (q-superchunk-port-0216).
 *
 * <p>Requires {@link VkComputeBackend#isAvailable()} and
 * {@link VkComputeBackend#isFp64()}; bit-exactness is claimed for the
 * fp64 path only (design q-0214 section 5).
 *
 * <p>Multi-slot pipeline (q-superchunk-port-0281): the batch-varying
 * buffers exist once per pipeline slot (see
 * {@link VkComputeProgram#setPipelineDepth}), {@link #submitBatch}
 * uploads into a leased slot and submits without waiting, and
 * {@link PendingBatch#awaitOutput()} performs the readback later.
 * {@link #generateBatch} is the synchronous composition of the two.
 * Results are bit-identical at any depth: same kernels, same inputs,
 * only the host-side overlap changes.
 */
public final class OverworldVkTerrain {

    private static final int BLOCKS_WORKGROUP_SIZE = 64;
    private static final int PACKED_PRIMER_WORDS_PER_CHUNK = 2048; // 65536 blocks / 32 bits
    private static final int HM_PARAMS_BYTES = 112; // 7 doubles (56B) + 14 ints/floats (56B)
    private static final double TOP_BLEND_0 = (double) (1.0F / 3.0F);
    private static final double TOP_BLEND_1 = (double) (2.0F / 3.0F);

    public record BatchOutput(double[] heightMaps, char[] primers, long elapsedNanos) {
    }

    /**
     * A batch submitted into one pipeline slot. {@link #awaitOutput()}
     * waits for the dispatch and reads the results back; it is
     * idempotent — the first call copies the results into heap arrays
     * and later calls return the same {@link BatchOutput}. If the slot
     * is needed for a new submission before the owner awaited, the
     * submission path awaits internally first, so a held PendingBatch
     * can never lose its results.
     */
    public static final class PendingBatch {
        private final VkComputeProgram.Submission submission;
        private final int slot;
        private final int numChunks;
        private final int seaLevel;
        private final char stoneId;
        private final char waterId;
        private final long startNanos;
        private BatchOutput output;

        private PendingBatch(VkComputeProgram.Submission submission, int slot, int numChunks,
                             int seaLevel, char stoneId, char waterId, long startNanos) {
            this.submission = submission;
            this.slot = slot;
            this.numChunks = numChunks;
            this.seaLevel = seaLevel;
            this.stoneId = stoneId;
            this.waterId = waterId;
            this.startNanos = startNanos;
        }

        public int slot() {
            return slot;
        }

        /** True once the GPU dispatch has finished (never blocks). */
        public boolean isComplete() {
            return output != null || submission.isComplete();
        }

        /** Waits for the dispatch, reads the results back and returns them. */
        public synchronized BatchOutput awaitOutput() {
            if (output != null) {
                return output;
            }
            submission.awaitCompletion();

            double[] heightMaps = new double[numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE];
            sHeightMaps[slot].mappedByteBuffer(heightMaps.length * Double.BYTES)
                    .asDoubleBuffer().get(heightMaps);

            int packedWordsCount = numChunks * PACKED_PRIMER_WORDS_PER_CHUNK;
            int[] scratch = sPackedScratch[slot];
            sPackedPrimers[slot].mappedByteBuffer(packedWordsCount * Integer.BYTES)
                    .asIntBuffer().get(scratch, 0, packedWordsCount);

            char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];
            unpackPrimers(scratch, numChunks, seaLevel, stoneId, waterId, primers);

            output = new BatchOutput(heightMaps, primers, System.nanoTime() - startNanos);
            if (slotPending[slot] == this) {
                slotPending[slot] = null;
            }
            return output;
        }
    }

    // Compiled programs and pooled persistently-mapped buffers are cached per
    // VkDevice. Buffers grow on demand and are reused across batches with zero
    // per-call vkCreateBuffer / vkAllocateMemory. Batch-varying buffers are
    // per pipeline slot; descriptor sets are (re)bound per slot only when the
    // slot's buffer generation changes.
    private static final Object RES_LOCK = new Object();
    private static VkComputeProgram heightmapProgram;
    private static VkComputeProgram blocksProgram;
    private static org.lwjgl.vulkan.VkDevice cachedDevice;
    private static int slotCount = 1;

    // Shared fixed buffer (written once at creation; identical for every slot)
    private static VkComputeProgram.Buffer bWeights;

    // Per-slot buffers (index = pipeline slot)
    private static VkComputeProgram.Buffer[] sPerms;
    private static VkComputeProgram.Buffer[] sOctCoords;
    private static VkComputeProgram.Buffer[] sHmParams;
    private static VkComputeProgram.Buffer[] sBlkParams;
    private static VkComputeProgram.Buffer[] sCoords;
    private static VkComputeProgram.Buffer[] sBase;
    private static VkComputeProgram.Buffer[] sVar;
    private static VkComputeProgram.Buffer[] sHeightMaps;
    private static VkComputeProgram.Buffer[] sPackedPrimers;
    private static int[][] sPackedScratch;
    /** Capacity (chunks) each slot's descriptor set is currently bound at; 0 = unbound. */
    private static int[] slotBoundCapacity;
    private static PendingBatch[] slotPending;

    // Chunk-sized pooled capacity (per slot), grows on demand
    private static int cachedCapacityChunks;

    private OverworldVkTerrain() {
    }

    private static void ensureDevice() {
        org.lwjgl.vulkan.VkDevice device = VkComputeBackend.getDevice();
        if (cachedDevice != device) {
            closePrograms();
            cachedDevice = device;
        }
    }

    private static int configuredDepth() {
        int depth = VkComputeBackend.config().batchPipelineDepth();
        return Math.max(1, Math.min(8, depth));
    }

    private static void ensureResources(int numChunks) {
        synchronized (RES_LOCK) {
            ensureDevice();
            int depth = configuredDepth();
            if (heightmapProgram != null && slotCount != depth) {
                // Pipeline depth is fixed at backend init; a mismatch can
                // only come from a device change, which already closed
                // the programs — rebuild defensively.
                closePrograms();
            }

            if (heightmapProgram == null) {
                heightmapProgram = VkComputeProgram.fromSpirvResource(VkKernelSource.HEIGHTMAP_SPV_RESOURCE, 8);
                heightmapProgram.setPipelineDepth(depth);
                bWeights = heightmapProgram.createBuffer(25L * Float.BYTES);
                bWeights.mappedByteBuffer(25 * Float.BYTES).asFloatBuffer()
                        .put(Mc1122OverworldParams.computeBiomeWeights());
                sPerms = new VkComputeProgram.Buffer[depth];
                sOctCoords = new VkComputeProgram.Buffer[depth];
                sHmParams = new VkComputeProgram.Buffer[depth];
                for (int s = 0; s < depth; s++) {
                    sPerms[s] = heightmapProgram.createBuffer(
                            (long) Mc1122OverworldParams.TOTAL_OCTAVES * 256L * Integer.BYTES);
                    sOctCoords[s] = heightmapProgram.createBuffer(
                            (long) Mc1122OverworldParams.TOTAL_OCTAVES * 3L * Double.BYTES);
                    sHmParams[s] = heightmapProgram.createBuffer(HM_PARAMS_BYTES);
                }
            }
            if (blocksProgram == null) {
                blocksProgram = VkComputeProgram.fromSpirvResource(VkKernelSource.BLOCKS_SPV_RESOURCE, 3);
                blocksProgram.setPipelineDepth(depth);
                sBlkParams = new VkComputeProgram.Buffer[depth];
                for (int s = 0; s < depth; s++) {
                    sBlkParams[s] = blocksProgram.createBuffer(Integer.BYTES);
                }
            }
            if (slotCount != depth || sCoords == null) {
                slotCount = depth;
                sCoords = new VkComputeProgram.Buffer[depth];
                sBase = new VkComputeProgram.Buffer[depth];
                sVar = new VkComputeProgram.Buffer[depth];
                sHeightMaps = new VkComputeProgram.Buffer[depth];
                sPackedPrimers = new VkComputeProgram.Buffer[depth];
                sPackedScratch = new int[depth][];
                slotBoundCapacity = new int[depth];
                slotPending = new PendingBatch[depth];
                cachedCapacityChunks = 0;
            }

            if (numChunks > cachedCapacityChunks) {
                // Growth destroys buffers, so every outstanding batch is
                // completed first; PendingBatch keeps its results in heap
                // arrays, so held handles stay valid.
                for (PendingBatch p : slotPending) {
                    if (p != null) {
                        p.awaitOutput();
                    }
                }
                heightmapProgram.awaitAllSlots();
                blocksProgram.awaitAllSlots();
                for (int s = 0; s < slotCount; s++) {
                    destroyQuietly(heightmapProgram, sCoords[s]);
                    destroyQuietly(heightmapProgram, sBase[s]);
                    destroyQuietly(heightmapProgram, sVar[s]);
                    destroyQuietly(heightmapProgram, sHeightMaps[s]);
                    destroyQuietly(blocksProgram, sPackedPrimers[s]);
                }

                int newCap = Math.max(numChunks, cachedCapacityChunks * 2);
                for (int s = 0; s < slotCount; s++) {
                    sCoords[s] = heightmapProgram.createBuffer((long) newCap * 2L * Integer.BYTES);
                    sBase[s] = heightmapProgram.createBuffer(
                            (long) newCap * Mc1122OverworldParams.BIOME_GRID_SIZE * Float.BYTES);
                    sVar[s] = heightmapProgram.createBuffer(
                            (long) newCap * Mc1122OverworldParams.BIOME_GRID_SIZE * Float.BYTES);
                    sHeightMaps[s] = heightmapProgram.createBuffer(
                            (long) newCap * Mc1122OverworldParams.HEIGHTMAP_SIZE * Double.BYTES);
                    sPackedPrimers[s] = blocksProgram.createBuffer(
                            (long) newCap * PACKED_PRIMER_WORDS_PER_CHUNK * Integer.BYTES);
                    sPackedScratch[s] = new int[newCap * PACKED_PRIMER_WORDS_PER_CHUNK];
                    slotBoundCapacity[s] = 0;
                }
                cachedCapacityChunks = newCap;
            }
        }
    }

    private static void destroyQuietly(VkComputeProgram program, VkComputeProgram.Buffer buffer) {
        if (program != null && buffer != null) {
            program.destroyBuffer(buffer);
        }
    }

    private static void closePrograms() {
        synchronized (RES_LOCK) {
            if (slotPending != null) {
                for (PendingBatch p : slotPending) {
                    if (p != null) {
                        try {
                            p.awaitOutput();
                        } catch (RuntimeException ignored) {
                            // Device is going away; results are unrecoverable.
                        }
                    }
                }
            }
            if (heightmapProgram != null) {
                heightmapProgram.close();
                heightmapProgram = null;
            }
            if (blocksProgram != null) {
                blocksProgram.close();
                blocksProgram = null;
            }
            bWeights = null;
            sPerms = null;
            sOctCoords = null;
            sHmParams = null;
            sBlkParams = null;
            sCoords = null;
            sBase = null;
            sVar = null;
            sHeightMaps = null;
            sPackedPrimers = null;
            sPackedScratch = null;
            slotBoundCapacity = null;
            slotPending = null;
            slotCount = 1;
            cachedCapacityChunks = 0;
            cachedDevice = null;
        }
    }

    private static double exactPow2Reciprocal(float v) {
        if (v > 0.0F && (Float.floatToRawIntBits(v) & 0x007FFFFF) == 0) {
            return 1.0 / (double) v;
        }
        return 0.0;
    }

    /**
     * Uploads one batch into a leased pipeline slot and submits it
     * without waiting. Complete it with {@link PendingBatch#awaitOutput()}.
     */
    public static PendingBatch submitBatch(
            OctaveTables tables, Settings settings,
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneId, char waterId) {
        if (!VkComputeBackend.isAvailable()) {
            throw new IllegalStateException("Vulkan compute backend is not available");
        }
        if (!VkComputeBackend.isFp64()) {
            throw new IllegalStateException("bit-exact Overworld kernels require shaderFloat64");
        }
        int numChunks = chunkCoords.length / 2;
        long start = System.nanoTime();

        ensureResources(numChunks);

        VkComputeProgram.SlotLease lease = heightmapProgram.leaseSlot();
        int slot = lease.slot();
        PendingBatch previous = slotPending[slot];
        if (previous != null) {
            // The lease already waited this slot's fence, so this copies
            // the previous batch's results out before its buffers are
            // overwritten; the previous owner still gets them from its
            // (now heap-resident) PendingBatch.
            previous.awaitOutput();
        }

        // Upload inputs directly into the slot's persistently-mapped buffers
        sCoords[slot].mappedByteBuffer(chunkCoords.length * Integer.BYTES).asIntBuffer().put(chunkCoords);
        sBase[slot].mappedByteBuffer(biomeBaseHeights.length * Float.BYTES).asFloatBuffer().put(biomeBaseHeights);
        sVar[slot].mappedByteBuffer(biomeHeightVars.length * Float.BYTES).asFloatBuffer().put(biomeHeightVars);

        byte[] perms = tables.perms();
        IntBuffer pi = sPerms[slot].mappedByteBuffer(perms.length * Integer.BYTES).asIntBuffer();
        for (int i = 0; i < perms.length; i++) {
            pi.put(i, perms[i] & 0xFF);
        }
        double[] coords = tables.coords();
        sOctCoords[slot].mappedByteBuffer(coords.length * Double.BYTES).asDoubleBuffer().put(coords);

        ByteBuffer hmParams = sHmParams[slot].mappedByteBuffer(HM_PARAMS_BYTES);
        DoubleBuffer dp = hmParams.asDoubleBuffer();
        IntBuffer ip = hmParams.asIntBuffer();
        FloatBuffer fp = hmParams.asFloatBuffer();
        dp.put(0, (double) (settings.coordinateScale() / settings.mainNoiseScaleX()));
        dp.put(1, (double) (settings.heightScale() / settings.mainNoiseScaleY()));
        dp.put(2, (double) (settings.coordinateScale() / settings.mainNoiseScaleZ()));
        dp.put(3, exactPow2Reciprocal(settings.lowerLimitScale()));
        dp.put(4, exactPow2Reciprocal(settings.upperLimitScale()));
        dp.put(5, TOP_BLEND_0);
        dp.put(6, TOP_BLEND_1);
        ip.put(14, numChunks);
        ip.put(15, settings.amplified() ? 1 : 0);
        fp.put(16, settings.coordinateScale());
        fp.put(17, settings.heightScale());
        fp.put(18, settings.upperLimitScale());
        fp.put(19, settings.lowerLimitScale());
        fp.put(20, settings.depthNoiseScaleX());
        fp.put(21, settings.depthNoiseScaleZ());
        fp.put(22, settings.baseSize());
        fp.put(23, settings.stretchY());
        fp.put(24, settings.biomeDepthWeight());
        fp.put(25, settings.biomeDepthOffset());
        fp.put(26, settings.biomeScaleWeight());
        fp.put(27, settings.biomeScaleOffset());

        sBlkParams[slot].mappedByteBuffer(Integer.BYTES).asIntBuffer().put(0, numChunks);

        if (slotBoundCapacity[slot] != cachedCapacityChunks) {
            heightmapProgram.updateDescriptors(slot,
                    sCoords[slot], sBase[slot], sVar[slot], bWeights,
                    sPerms[slot], sOctCoords[slot], sHeightMaps[slot], sHmParams[slot]);
            blocksProgram.updateDescriptors(slot,
                    sHeightMaps[slot], sPackedPrimers[slot], sBlkParams[slot]);
            slotBoundCapacity[slot] = cachedCapacityChunks;
        }

        // Single command buffer + single submit: heightmap -> barrier -> blocks
        int heightmapGroups = numChunks * 25;
        int blocksGroups = (numChunks * 512 + BLOCKS_WORKGROUP_SIZE - 1) / BLOCKS_WORKGROUP_SIZE;
        VkComputeProgram.Submission submission =
                lease.submitChained(heightmapGroups, blocksProgram, blocksGroups);

        PendingBatch pending = new PendingBatch(submission, slot, numChunks,
                settings.seaLevel(), stoneId, waterId, start);
        slotPending[slot] = pending;
        return pending;
    }

    /** Synchronous batch: submit + readback (the pre-q-0281 shape). */
    public static BatchOutput generateBatch(
            OctaveTables tables, Settings settings,
            int[] chunkCoords, float[] biomeBaseHeights, float[] biomeHeightVars,
            char stoneId, char waterId) {
        return submitBatch(tables, settings, chunkCoords, biomeBaseHeights, biomeHeightVars,
                stoneId, waterId).awaitOutput();
    }

    private static void unpackPrimers(
            int[] packedWords, int numChunks, int seaLevel,
            char stoneId, char waterId, char[] primers) {
        for (int c = 0; c < numChunks; c++) {
            int prBase = c << 16;
            int wChunk = c << 11;
            for (int x = 0; x < 16; x++) {
                int xBase = prBase | (x << 12);
                int wX = wChunk | (x << 7);
                for (int l = 0; l < 4; l++) {
                    int z0 = xBase | ((l * 4) << 8);
                    int z1 = z0 + 256;
                    int z2 = z0 + 512;
                    int z3 = z0 + 768;
                    int wXL = wX | (l << 5);
                    for (int i2 = 0; i2 < 32; i2++) {
                        int word = packedWords[wXL | i2];
                        int baseY = i2 << 3;
                        if (word == 0) {
                            if (baseY >= seaLevel) {
                                continue;
                            }
                            if (baseY + 8 <= seaLevel) {
                                fill8(primers, z0 + baseY, waterId);
                                fill8(primers, z1 + baseY, waterId);
                                fill8(primers, z2 + baseY, waterId);
                                fill8(primers, z3 + baseY, waterId);
                            } else {
                                int waterCount = seaLevel - baseY;
                                for (int j2 = 0; j2 < waterCount; j2++) {
                                    primers[z0 + baseY + j2] = waterId;
                                    primers[z1 + baseY + j2] = waterId;
                                    primers[z2 + baseY + j2] = waterId;
                                    primers[z3 + baseY + j2] = waterId;
                                }
                            }
                        } else if (word == -1) {
                            fill8(primers, z0 + baseY, stoneId);
                            fill8(primers, z1 + baseY, stoneId);
                            fill8(primers, z2 + baseY, stoneId);
                            fill8(primers, z3 + baseY, stoneId);
                        } else if (baseY >= seaLevel) {
                            unpackByteAboveSea(primers, z0 + baseY, word & 0xFF, stoneId);
                            unpackByteAboveSea(primers, z1 + baseY, (word >>> 8) & 0xFF, stoneId);
                            unpackByteAboveSea(primers, z2 + baseY, (word >>> 16) & 0xFF, stoneId);
                            unpackByteAboveSea(primers, z3 + baseY, (word >>> 24) & 0xFF, stoneId);
                        } else if (baseY + 8 <= seaLevel) {
                            unpackByteBelowSea(primers, z0 + baseY, word & 0xFF, stoneId, waterId);
                            unpackByteBelowSea(primers, z1 + baseY, (word >>> 8) & 0xFF, stoneId, waterId);
                            unpackByteBelowSea(primers, z2 + baseY, (word >>> 16) & 0xFF, stoneId, waterId);
                            unpackByteBelowSea(primers, z3 + baseY, (word >>> 24) & 0xFF, stoneId, waterId);
                        } else {
                            unpackByteMixed(primers, z0 + baseY, word & 0xFF, baseY, seaLevel, stoneId, waterId);
                            unpackByteMixed(primers, z1 + baseY, (word >>> 8) & 0xFF, baseY, seaLevel, stoneId, waterId);
                            unpackByteMixed(primers, z2 + baseY, (word >>> 16) & 0xFF, baseY, seaLevel, stoneId, waterId);
                            unpackByteMixed(primers, z3 + baseY, (word >>> 24) & 0xFF, baseY, seaLevel, stoneId, waterId);
                        }
                    }
                }
            }
        }
    }

    private static void fill8(char[] p, int off, char val) {
        p[off] = val;
        p[off + 1] = val;
        p[off + 2] = val;
        p[off + 3] = val;
        p[off + 4] = val;
        p[off + 5] = val;
        p[off + 6] = val;
        p[off + 7] = val;
    }

    private static void unpackByteAboveSea(char[] p, int off, int b, char stoneId) {
        if (b == 0) {
            return;
        }
        if (b == 0xFF) {
            fill8(p, off, stoneId);
            return;
        }
        if ((b & 1) != 0) p[off] = stoneId;
        if ((b & 2) != 0) p[off + 1] = stoneId;
        if ((b & 4) != 0) p[off + 2] = stoneId;
        if ((b & 8) != 0) p[off + 3] = stoneId;
        if ((b & 16) != 0) p[off + 4] = stoneId;
        if ((b & 32) != 0) p[off + 5] = stoneId;
        if ((b & 64) != 0) p[off + 6] = stoneId;
        if ((b & 128) != 0) p[off + 7] = stoneId;
    }

    private static void unpackByteBelowSea(char[] p, int off, int b, char stoneId, char waterId) {
        if (b == 0) {
            fill8(p, off, waterId);
            return;
        }
        if (b == 0xFF) {
            fill8(p, off, stoneId);
            return;
        }
        p[off] = (b & 1) != 0 ? stoneId : waterId;
        p[off + 1] = (b & 2) != 0 ? stoneId : waterId;
        p[off + 2] = (b & 4) != 0 ? stoneId : waterId;
        p[off + 3] = (b & 8) != 0 ? stoneId : waterId;
        p[off + 4] = (b & 16) != 0 ? stoneId : waterId;
        p[off + 5] = (b & 32) != 0 ? stoneId : waterId;
        p[off + 6] = (b & 64) != 0 ? stoneId : waterId;
        p[off + 7] = (b & 128) != 0 ? stoneId : waterId;
    }

    private static void unpackByteMixed(
            char[] p, int off, int b, int baseY, int seaLevel, char stoneId, char waterId) {
        for (int j2 = 0; j2 < 8; j2++) {
            p[off + j2] = ((b & (1 << j2)) != 0)
                    ? stoneId
                    : (baseY + j2 < seaLevel ? waterId : 0);
        }
    }
}
