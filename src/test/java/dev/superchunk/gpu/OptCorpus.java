package dev.superchunk.gpu;

import dev.superchunk.gpu.Mc1122OverworldParams.OctaveTables;
import dev.superchunk.gpu.Mc1122OverworldParams.Settings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * Frozen input/output corpus for the SuperChunk optimization harness
 * (superchunk-optloop-1213).
 *
 * <p>The optimization loop may only change kernel/host code whose outputs
 * stay bit-exact against this corpus. A corpus case fixes (seed, settings,
 * chunk count); the expected output is pinned as the SHA-256 of the CPU
 * twin's ({@link Mc1122CpuReference}) heightmap raw bits + block primers.
 * The corpus manifest ({@code optharness/corpus-manifest.txt}) is frozen:
 * regenerating it to match changed code defeats the gate, and the gate
 * driver treats the manifest as a protected file.
 *
 * <p>The same manifest format drives a second, unpublished holdout corpus
 * whose manifest lives outside this repository; the gate test accepts an
 * external manifest via {@code -Dsuperchunk.opt.manifest=<path>}. The
 * {@code kernel} column exists so Nether/End cases can be added later
 * without a format change; only {@code overworld} is implemented.
 */
public final class OptCorpus {

    public record Case(String id, String kernel, long seed, boolean amplified, int chunks,
                       String expectedSha256) {
        public Settings settings() {
            return amplified ? Settings.vanillaAmplified() : Settings.vanillaDefault();
        }

        public Case withHash(String sha256) {
            return new Case(id, kernel, seed, amplified, chunks, sha256);
        }
    }

    public record Outputs(double[] heightMaps, char[] primers) {
    }

    private OptCorpus() {
    }

    /** Parses manifest lines: {@code id kernel seed settings chunks sha256}; '#' starts a comment. */
    public static List<Case> parseManifest(List<String> lines) {
        List<Case> out = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split("\\s+");
            if (f.length != 6) {
                throw new IllegalArgumentException("bad manifest line: " + raw);
            }
            boolean amplified = switch (f[3]) {
                case "default" -> false;
                case "amplified" -> true;
                default -> throw new IllegalArgumentException("bad settings in line: " + raw);
            };
            out.add(new Case(f[0], f[1], Long.parseLong(f[2]), amplified,
                    Integer.parseInt(f[4]), f[5]));
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("manifest has no cases");
        }
        return out;
    }

    /** SHA-256 over heightmap raw bits (little-endian) followed by primer values (little-endian ints). */
    public static String sha256Hex(Outputs out) {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        ByteBuffer hm = ByteBuffer.allocate(out.heightMaps().length * Long.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (double d : out.heightMaps()) {
            hm.putLong(Double.doubleToRawLongBits(d));
        }
        md.update(hm.array());
        ByteBuffer pr = ByteBuffer.allocate(out.primers().length * Integer.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (char c : out.primers()) {
            pr.putInt(c);
        }
        md.update(pr.array());
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** Runs the CPU twin (oracle) for a case. Pure Java; no Vulkan device needed. */
    public static Outputs runCpu(Case c) {
        if (!"overworld".equals(c.kernel())) {
            throw new IllegalArgumentException("kernel not implemented in harness v1: " + c.kernel());
        }
        OctaveTables tables = OctaveTables.fromWorldSeed(c.seed());
        Settings settings = c.settings();
        float[] weights = Mc1122OverworldParams.computeBiomeWeights();
        Mc1122NoiseParity.TestBatch batch = Mc1122NoiseParity.buildTestBatch(c.seed(), c.chunks());
        double[] refHm = new double[c.chunks() * Mc1122OverworldParams.HEIGHTMAP_SIZE];
        char[] refPrimers = new char[c.chunks() * Mc1122OverworldParams.PRIMER_SIZE];
        for (int i = 0; i < c.chunks(); i++) {
            double[] hm = Mc1122CpuReference.generateHeightmap(
                    tables, settings, weights,
                    batch.chunkCoords()[i * 2], batch.chunkCoords()[i * 2 + 1],
                    batch.biomeBaseHeights(), batch.biomeHeightVars(),
                    i * Mc1122OverworldParams.BIOME_GRID_SIZE);
            System.arraycopy(hm, 0, refHm, i * Mc1122OverworldParams.HEIGHTMAP_SIZE, hm.length);
            Mc1122CpuReference.setBlocksInChunk(
                    hm, settings.seaLevel(),
                    Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID,
                    refPrimers, i * Mc1122OverworldParams.PRIMER_SIZE);
        }
        return new Outputs(refHm, refPrimers);
    }

    /** Runs the Vulkan candidate path for a case. Caller owns VkComputeBackend init/shutdown. */
    public static Outputs runVk(Case c) {
        if (!"overworld".equals(c.kernel())) {
            throw new IllegalArgumentException("kernel not implemented in harness v1: " + c.kernel());
        }
        OctaveTables tables = OctaveTables.fromWorldSeed(c.seed());
        Mc1122NoiseParity.TestBatch batch = Mc1122NoiseParity.buildTestBatch(c.seed(), c.chunks());
        OverworldVkTerrain.BatchOutput out = OverworldVkTerrain.generateBatch(
                tables, c.settings(),
                batch.chunkCoords(), batch.biomeBaseHeights(), batch.biomeHeightVars(),
                Mc1122NoiseParity.TEST_STONE_ID, Mc1122NoiseParity.TEST_WATER_ID);
        return new Outputs(out.heightMaps(), out.primers());
    }
}
