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
 */
public final class OverworldVkTerrain {

    private static final int BLOCKS_WORKGROUP_SIZE = 64;
    private static final int PACKED_PRIMER_WORDS_PER_CHUNK = 2048; // 65536 blocks / 32 bits
    private static final int HM_PARAMS_BYTES = 112; // 7 doubles (56B) + 14 ints/floats (56B)
    private static final double TOP_BLEND_0 = (double) (1.0F / 3.0F);
    private static final double TOP_BLEND_1 = (double) (2.0F / 3.0F);

    public record BatchOutput(double[] heightMaps, char[] primers, long elapsedNanos) {
    }

    // Compiled programs and pooled persistently-mapped buffers are cached per
    // VkDevice. Buffers grow on demand and are reused across batches with zero
    // per-call vkCreateBuffer / vkAllocateMemory / vkUpdateDescriptorSets.
    private static VkComputeProgram heightmapProgram;
    private static VkComputeProgram blocksProgram;
    private static org.lwjgl.vulkan.VkDevice cachedDevice;

    // Fixed-size buffers (allocated once per device)
    private static VkComputeProgram.Buffer bWeights;
    private static VkComputeProgram.Buffer bPerms;
    private static VkComputeProgram.Buffer bOctCoords;
    private static VkComputeProgram.Buffer bHmParams;
    private static VkComputeProgram.Buffer bBlkParams;

    // Chunk-sized pooled buffers (reallocated only when numChunks > cachedCapacityChunks)
    private static int cachedCapacityChunks;
    private static VkComputeProgram.Buffer bCoords;
    private static VkComputeProgram.Buffer bBase;
    private static VkComputeProgram.Buffer bVar;
    private static VkComputeProgram.Buffer bHeightMaps;
    private static VkComputeProgram.Buffer bPackedPrimers;
    private static int[] packedScratch;

    private OverworldVkTerrain() {
    }

    private static void ensureDevice() {
        org.lwjgl.vulkan.VkDevice device = VkComputeBackend.getDevice();
        if (cachedDevice != device) {
            closePrograms();
            cachedDevice = device;
        }
    }

    private static void ensureResources(int numChunks) {
        ensureDevice();
        boolean descriptorsDirty = false;

        if (heightmapProgram == null) {
            heightmapProgram = VkComputeProgram.compile(VkKernelSource.loadHeightmapProgramSource(), 8);
            bWeights = heightmapProgram.createBuffer(25L * Float.BYTES);
            bWeights.mappedByteBuffer(25 * Float.BYTES).asFloatBuffer()
                    .put(Mc1122OverworldParams.computeBiomeWeights());
            bPerms = heightmapProgram.createBuffer(
                    (long) Mc1122OverworldParams.TOTAL_OCTAVES * 256L * Integer.BYTES);
            bOctCoords = heightmapProgram.createBuffer(
                    (long) Mc1122OverworldParams.TOTAL_OCTAVES * 3L * Double.BYTES);
            bHmParams = heightmapProgram.createBuffer(HM_PARAMS_BYTES);
            descriptorsDirty = true;
        }
        if (blocksProgram == null) {
            blocksProgram = VkComputeProgram.compile(VkKernelSource.loadBlocksProgramSource(), 3);
            bBlkParams = blocksProgram.createBuffer(Integer.BYTES);
            descriptorsDirty = true;
        }

        if (numChunks > cachedCapacityChunks) {
            destroyQuietly(heightmapProgram, bCoords);
            destroyQuietly(heightmapProgram, bBase);
            destroyQuietly(heightmapProgram, bVar);
            destroyQuietly(heightmapProgram, bHeightMaps);
            destroyQuietly(blocksProgram, bPackedPrimers);

            int newCap = Math.max(numChunks, cachedCapacityChunks * 2);
            bCoords = heightmapProgram.createBuffer((long) newCap * 2L * Integer.BYTES);
            bBase = heightmapProgram.createBuffer(
                    (long) newCap * Mc1122OverworldParams.BIOME_GRID_SIZE * Float.BYTES);
            bVar = heightmapProgram.createBuffer(
                    (long) newCap * Mc1122OverworldParams.BIOME_GRID_SIZE * Float.BYTES);
            bHeightMaps = heightmapProgram.createBuffer(
                    (long) newCap * Mc1122OverworldParams.HEIGHTMAP_SIZE * Double.BYTES);
            bPackedPrimers = blocksProgram.createBuffer(
                    (long) newCap * PACKED_PRIMER_WORDS_PER_CHUNK * Integer.BYTES);
            packedScratch = new int[newCap * PACKED_PRIMER_WORDS_PER_CHUNK];
            cachedCapacityChunks = newCap;
            descriptorsDirty = true;
        }

        if (descriptorsDirty) {
            heightmapProgram.updateDescriptors(
                    bCoords, bBase, bVar, bWeights, bPerms, bOctCoords, bHeightMaps, bHmParams);
            blocksProgram.updateDescriptors(bHeightMaps, bPackedPrimers, bBlkParams);
        }
    }

    private static void destroyQuietly(VkComputeProgram program, VkComputeProgram.Buffer buffer) {
        if (program != null && buffer != null) {
            program.destroyBuffer(buffer);
        }
    }

    private static void closePrograms() {
        if (heightmapProgram != null) {
            heightmapProgram.close();
            heightmapProgram = null;
        }
        if (blocksProgram != null) {
            blocksProgram.close();
            blocksProgram = null;
        }
        bWeights = null;
        bPerms = null;
        bOctCoords = null;
        bHmParams = null;
        bBlkParams = null;
        bCoords = null;
        bBase = null;
        bVar = null;
        bHeightMaps = null;
        bPackedPrimers = null;
        packedScratch = null;
        cachedCapacityChunks = 0;
        cachedDevice = null;
    }

    private static double exactPow2Reciprocal(float v) {
        if (v > 0.0F && (Float.floatToRawIntBits(v) & 0x007FFFFF) == 0) {
            return 1.0 / (double) v;
        }
        return 0.0;
    }

    public static synchronized BatchOutput generateBatch(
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

        // Upload inputs directly into persistently-mapped host-cached buffers
        bCoords.mappedByteBuffer(chunkCoords.length * Integer.BYTES).asIntBuffer().put(chunkCoords);
        bBase.mappedByteBuffer(biomeBaseHeights.length * Float.BYTES).asFloatBuffer().put(biomeBaseHeights);
        bVar.mappedByteBuffer(biomeHeightVars.length * Float.BYTES).asFloatBuffer().put(biomeHeightVars);

        byte[] perms = tables.perms();
        IntBuffer pi = bPerms.mappedByteBuffer(perms.length * Integer.BYTES).asIntBuffer();
        for (int i = 0; i < perms.length; i++) {
            pi.put(i, perms[i] & 0xFF);
        }
        double[] coords = tables.coords();
        bOctCoords.mappedByteBuffer(coords.length * Double.BYTES).asDoubleBuffer().put(coords);

        ByteBuffer hmParams = bHmParams.mappedByteBuffer(HM_PARAMS_BYTES);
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

        bBlkParams.mappedByteBuffer(Integer.BYTES).asIntBuffer().put(0, numChunks);

        // Single command buffer + single submit: heightmap -> barrier -> blocks
        int heightmapGroups = numChunks * 25;
        int blocksGroups = (numChunks * 512 + BLOCKS_WORKGROUP_SIZE - 1) / BLOCKS_WORKGROUP_SIZE;
        heightmapProgram.dispatchChained(heightmapGroups, blocksProgram, blocksGroups);

        // Read back fp64 heightmaps + 1-bit packed primers directly from host-cached memory
        double[] heightMaps = new double[numChunks * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        bHeightMaps.mappedByteBuffer(heightMaps.length * Double.BYTES).asDoubleBuffer().get(heightMaps);

        int packedWordsCount = numChunks * PACKED_PRIMER_WORDS_PER_CHUNK;
        bPackedPrimers.mappedByteBuffer(packedWordsCount * Integer.BYTES)
                .asIntBuffer().get(packedScratch, 0, packedWordsCount);

        char[] primers = new char[numChunks * Mc1122OverworldParams.PRIMER_SIZE];
        unpackPrimers(packedScratch, numChunks, settings.seaLevel(), stoneId, waterId, primers);

        return new BatchOutput(heightMaps, primers, System.nanoTime() - start);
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
