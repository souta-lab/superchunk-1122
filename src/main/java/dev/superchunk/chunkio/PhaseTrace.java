package dev.superchunk.chunkio;

import dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Phase-separation instrument for census301 Phase 1A unit F
 * (q-superchunk-port-0396).
 *
 * <p>Purpose: census394 left 193 chunks whose Sections differ between
 * the off/off2 arms even after unit A (deterministic populate order)
 * and unit B (strict save guard on the chunk's own TerrainPopulated
 * flag). The surviving hypothesis (unit F's predecessor analysis,
 * sc-phase1a395-1219) is a populate-cascade x save-timing race: vanilla
 * decoration for a chunk writes into a 2x2 area, so a chunk can be
 * saved after its own populate completed but before a neighbouring
 * populate that would still write into it has run — the write is then
 * missing on disk. The desk analysis could not separate that from
 * "the chunk's own populate content itself varies", because no
 * snapshot at save time existed. This instrument is that snapshot.
 *
 * <p>For every save attempt (recorded at {@code AnvilChunkLoader.saveChunk}
 * HEAD by {@code PopulatedSaveGuardMixin}, regardless of the chunk's own
 * TP flag and regardless of whether the strict guard later cancels the
 * save) it appends one CSV row:
 *
 * <pre>
 * chunkX,chunkZ,saveNanos,sectionsHash,selfPopulated,
 * srcSelfNanos,srcWestNanos,srcNorthNanos,srcNorthWestNanos,cascadePending,
 * srcEastNanos,srcSouthNanos,srcSouthEastNanos,srcSouthWestNanos,srcNorthEastNanos,
 * cascadePending3x3
 * </pre>
 *
 * <ul>
 *   <li>{@code sectionsHash}: FNV-1a 64-bit over every section's block
 *       state ids (via {@link Block#getStateId}) plus the raw
 *       BlockLight and SkyLight nibble arrays, in section order
 *       Y0..Y15, with an explicit marker for absent sections. Two saves
 *       of the same chunk content hash identically; any Blocks / Data /
 *       BlockLight / SkyLight difference (the subfields seen in
 *       census394) changes the hash.</li>
 *   <li>Cascade source set S(x,z) = {(x,z), (x-1,z), (x,z-1),
 *       (x-1,z-1)}: in vanilla 1.12.2, {@code Chunk.populate} decorates
 *       the 2x2 block of chunks anchored at the populating chunk (its
 *       gate is exactly the east/south/south-east ACCESSIBLE deps in
 *       {@code ChunkStage.populateDependencies}), so the populates that
 *       can write INTO (x,z) are its own and those anchored one chunk
 *       west, north, and north-west. {@code src*Nanos} is each source's
 *       last populate-completion nanoTime from
 *       {@link ChunkSystem#populateCompletedNanos} (-1 = never
 *       recorded).</li>
 *   <li>{@code cascadePending}: 1 iff any source other than self has
 *       completion -1 or &gt; saveNanos at save time — i.e. a cascade
 *       that could still write into this chunk had not finished when
 *       the chunk was saved. This is the mechanical classifier the
 *       unit F PREREG (sc-phase1a396-1219 RESULT) fixes in advance:
 *       a differing chunk whose final save row has cascadePending=1 is
 *       cascade-race type; cascadePending=0 is solo type (own-populate
 *       content variance, unit E / structure scope).</li>
 *   <li>{@code populateHash} (q-superchunk-port-0408, unit H, G1 branch):
 *       appended after {@code cascadePending3x3} so the prefix stays
 *       comparable with earlier legs. It is the {@code sectionsHash} of
 *       this chunk captured at the moment its OWN populate cascade
 *       completed (recorded by {@code ChunkSystem.timedPopulate} into
 *       {@code ChunkSystem#populateCompletedHash}), or the literal
 *       {@code none} when no own-populate completion was recorded for
 *       this chunk. Comparing it with the save-time {@code sectionsHash}
 *       separates the two G1 sub-seats fixed in advance by the unit H
 *       PREREG (sc-phase1a408leg-1219 RESULT): if two runs' populateHash
 *       values already differ, the chunk's content had diverged by
 *       own-populate completion (populate-internal randomness / read
 *       order); if populateHash matches but the save-time sectionsHash
 *       differs, the divergence arrived after own-populate completion
 *       (a later neighbour cascade writing into this chunk).</li>
 *   <li>{@code preHash} (q-superchunk-port-0412, unit J): appended
 *       after {@code populateHash} so the prefix stays comparable with
 *       earlier legs. It is the {@code sectionsHash} of this chunk
 *       captured immediately BEFORE its own populate cascade started
 *       (recorded by {@code ChunkSystem.timedPopulate} into
 *       {@code ChunkSystem#populateStartHash}), or the literal
 *       {@code none} when no own-populate start was recorded. The unit J
 *       separation fixed in advance by q-superchunk-port-0412: if two
 *       runs' preHash values already differ, the divergence existed
 *       before own populate began (neighbour writes / terrain input);
 *       if preHash matches but populateHash differs, the divergence
 *       arose inside the own populate run (decoration read order /
 *       randomness).</li>
 *   <li>{@code terrainHash} (q-superchunk-port-0413, unit K): appended
 *       after {@code preHash} so the prefix stays comparable with
 *       earlier legs. It is the {@code sectionsHash} of this chunk
 *       captured immediately AFTER its terrain generation completed
 *       (recorded by {@code ChunkSystem} at the end of BASE
 *       materialize into {@code ChunkSystem#terrainCompletedHash}),
 *       or the literal {@code none} when no terrain generation was
 *       recorded for the chunk. The unit K separation fixed in
 *       advance by q-superchunk-port-0413: if two runs' terrainHash
 *       values already differ, the divergence was present in the
 *       terrain-generation output itself (terrain input side); if
 *       terrainHash matches but preHash differs, the divergence came
 *       from neighbour writes between terrain completion and the
 *       start of own populate.</li>
 *   <li>{@code preSrc<Dir>Hash} x8 (q-superchunk-port-0417, unit M):
 *       appended after {@code terrainHash} so the prefix stays
 *       comparable with earlier legs. At the same instant the unit J
 *       {@code preHash} snapshot is taken (own-populate start, in
 *       {@code ChunkSystem.timedPopulate}), the boundary band of this
 *       chunk facing each of the eight neighbours is hashed
 *       separately, decomposing preHash by direction of arrival. The
 *       band for a direction is the 8-block-deep strip of this chunk
 *       along that side (west: local x in [0,8); east: [8,16); north:
 *       local z in [0,8); south: [8,16); diagonals: the corresponding
 *       8x8 corner quadrant) — 8 blocks is the maximum depth a
 *       neighbouring chunk's vanilla populate can write into this
 *       chunk, so the band covers every cell that neighbour's cascade
 *       could already have written by this instant. A direction whose
 *       neighbour had not completed any populate through the chunk
 *       system at snapshot time ({@code populateCompletedNanos} -1,
 *       i.e. its boundary writes have not arrived) is recorded as the
 *       literal {@code none}, mirroring the existing hash columns.
 *       The unit M separation is fixed in advance by PREREG-0417
 *       (sc-unitm417-1219): per-direction mismatch rates over the
 *       (nb) population, against the (in) control group, decide
 *       whether the content divergence preHash carries arrives from
 *       one dominant direction, diffuses from several, or sits
 *       outside the boundary bands entirely.</li>
 *   <li>{@code srcEastNanos} .. {@code srcNorthEastNanos} and
 *       {@code cascadePending3x3} (q-superchunk-port-0400, unit D'):
 *       the same completion times for the remaining five neighbours
 *       (east, south, south-east, south-west, north-east), appended
 *       after the original columns so the 2x2 prefix stays comparable
 *       with the q-0398 leg's CSV. {@code cascadePending3x3} applies
 *       the pending test to all eight neighbours, matching the strict
 *       save guard's widened 3x3 source set exactly — the unit F
 *       PREREG connection condition requires instrument and guard to
 *       share one S definition.</li>
 * </ul>
 *
 * <p>Opt-in only: enabled by {@code chunkio.phaseTrace=true} (default
 * false). Output path: system property {@code superchunk.phaseTrace.file},
 * default {@code phase-trace.csv} in the working directory. All
 * failures are swallowed into {@link #ERRORS}; the instrument must
 * never break or block the save path beyond its hashing cost (one
 * pass over the chunk's sections per save attempt, measurement runs
 * only).
 */
public final class PhaseTrace {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-PhaseTrace");
    private static final AtomicLong ROWS = new AtomicLong();
    private static final AtomicLong ERRORS = new AtomicLong();
    private static final Object WRITE_LOCK = new Object();
    private static volatile BufferedWriter writer;

    private PhaseTrace() {
    }

    /** Records one save attempt. Never throws. */
    public static void recordSaveAttempt(Chunk chunk, ChunkSystem system) {
        if (chunk == null) {
            return;
        }
        try {
            long saveNanos = System.nanoTime();
            long hash = sectionsHash(chunk);
            int x = chunk.x;
            int z = chunk.z;
            long self = system == null ? -1L : system.populateCompletedNanos(x, z);
            long west = system == null ? -1L : system.populateCompletedNanos(x - 1, z);
            long north = system == null ? -1L : system.populateCompletedNanos(x, z - 1);
            long northWest = system == null ? -1L : system.populateCompletedNanos(x - 1, z - 1);
            boolean pending = isPending(west, saveNanos) || isPending(north, saveNanos)
                    || isPending(northWest, saveNanos);
            long east = system == null ? -1L : system.populateCompletedNanos(x + 1, z);
            long south = system == null ? -1L : system.populateCompletedNanos(x, z + 1);
            long southEast = system == null ? -1L : system.populateCompletedNanos(x + 1, z + 1);
            long southWest = system == null ? -1L : system.populateCompletedNanos(x - 1, z + 1);
            long northEast = system == null ? -1L : system.populateCompletedNanos(x + 1, z - 1);
            boolean pending3x3 = pending || isPending(east, saveNanos) || isPending(south, saveNanos)
                    || isPending(southEast, saveNanos) || isPending(southWest, saveNanos)
                    || isPending(northEast, saveNanos);
            Long populateHash = system == null ? null : system.populateCompletedHash(x, z);
            Long preHash = system == null ? null : system.populateStartHash(x, z);
            Long terrainHash = system == null ? null : system.terrainCompletedHash(x, z);
            Long[] preSrcHash = system == null ? null : system.populateStartSrcHash(x, z);
            String row = x + "," + z + "," + saveNanos + "," + Long.toHexString(hash) + ","
                    + (chunk.isTerrainPopulated() ? 1 : 0) + ","
                    + self + "," + west + "," + north + "," + northWest + ","
                    + (pending ? 1 : 0) + ","
                    + east + "," + south + "," + southEast + "," + southWest + "," + northEast + ","
                    + (pending3x3 ? 1 : 0) + ","
                    + (populateHash == null ? "none" : Long.toHexString(populateHash)) + ","
                    + (preHash == null ? "none" : Long.toHexString(preHash)) + ","
                    + (terrainHash == null ? "none" : Long.toHexString(terrainHash)) + ","
                    + preSrcColumns(preSrcHash)
                    + nbrColumns(system, x, z) + "\n";
            writeRow(row);
            ROWS.incrementAndGet();
        } catch (Throwable t) {
            if (ERRORS.incrementAndGet() == 1L) {
                LOGGER.warn("PhaseTrace: recording failed (instrument only, save unaffected)", t);
            }
        }
    }

    private static boolean isPending(long completedNanos, long saveNanos) {
        return completedNanos < 0L || completedNanos > saveNanos;
    }

    /**
     * PREREG-0441 (q-superchunk-port-0441): neighbour state snapshot at
     * the instant of a chunk's own populate start. Per direction d
     * (order = SRC_DIR_* / preSrc&lt;Dir&gt;Hash order): genSeq / popSeq
     * are the neighbour's generation / populate completion sequence
     * numbers (-1 = none recorded); state is 0 = not generated,
     * 1 = generated but not populated, 2 = populated, 3 = populated
     * with a cascade still pending into it (the unit F 2x2 pending
     * test applied to that neighbour, excluding its own completion);
     * cascadeMask bit d is set iff direction d's neighbour counts as
     * cascade-pending under that same test at this instant.
     */
    public static ChunkSystem.NbrSnapshot snapshotNeighbourState(ChunkSystem system, int x, int z) {
        long[] gen = new long[8];
        long[] pop = new long[8];
        int[] state = new int[8];
        int mask = 0;
        long now = System.nanoTime();
        for (int d = 0; d < 8; d++) {
            int nx = x + SRC_DIR_DX[d];
            int nz = z + SRC_DIR_DZ[d];
            gen[d] = system.generationSeq(nx, nz);
            pop[d] = system.populateSeq(nx, nz);
            boolean cascadePending = isPending(system.populateCompletedNanos(nx - 1, nz), now)
                    || isPending(system.populateCompletedNanos(nx, nz - 1), now)
                    || isPending(system.populateCompletedNanos(nx - 1, nz - 1), now);
            if (cascadePending) {
                mask |= (1 << d);
            }
            if (gen[d] < 0L) {
                state[d] = 0;
            } else if (pop[d] < 0L) {
                state[d] = 1;
            } else {
                state[d] = cascadePending ? 3 : 2;
            }
        }
        return new ChunkSystem.NbrSnapshot(gen, pop, state, mask);
    }

    /** PREREG-0441 columns appended after preSrc&lt;Dir&gt;Hash, from the stored populate-start snapshot. */
    private static String nbrColumns(ChunkSystem system, int x, int z) {
        if (system == null) {
            StringBuilder sb = new StringBuilder(",-1,-1");
            for (int d = 0; d < 24; d++) {
                sb.append(",-1");
            }
            sb.append(",0");
            return sb.toString();
        }
        ChunkSystem.NbrSnapshot snap = system.populateStartNbrSnapshot(x, z);
        if (snap == null) {
            // No populate start recorded through the chunk system for
            // this chunk (e.g. a save before its populate): fall back
            // to the live neighbour state at save time.
            snap = snapshotNeighbourState(system, x, z);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(',').append(system.generationSeq(x, z));
        sb.append(',').append(system.populateSeq(x, z));
        for (int d = 0; d < 8; d++) {
            sb.append(',').append(snap.genSeq[d]);
        }
        for (int d = 0; d < 8; d++) {
            sb.append(',').append(snap.popSeq[d]);
        }
        for (int d = 0; d < 8; d++) {
            sb.append(',').append(snap.state[d]);
        }
        sb.append(',').append(snap.cascadeMask);
        return sb.toString();
    }

    /**
     * Unit H (q-superchunk-port-0408): sections hash of {@code chunk} at
     * its own populate completion, for {@code ChunkSystem} to store.
     * Same hash function as the save-time {@code sectionsHash} column so
     * the two are directly comparable.
     */
    public static long snapshotHashAtPopulate(Chunk chunk) {
        return sectionsHash(chunk);
    }

    // Unit M (q-superchunk-port-0417) direction order, fixed to match
    // the preSrc<Dir>Hash column order in the CSV header:
    // West, North, NorthWest, East, South, SouthEast, SouthWest,
    // NorthEast — the same relative order as the src<Dir>Nanos columns.
    private static final int[] SRC_DIR_DX = {-1, 0, -1, 1, 0, 1, -1, 1};
    private static final int[] SRC_DIR_DZ = {0, -1, -1, 0, 1, 1, 1, -1};
    // Boundary band per direction, in this chunk's local coordinates:
    // the 8-block-deep strip along the side facing that neighbour
    // (diagonals take the 8x8 corner quadrant). 8 blocks is the
    // maximum depth a neighbouring populate can write into this chunk
    // in vanilla 1.12.2, so the band covers the full arrival region.
    private static final int[] SRC_BAND_X0 = {0, 0, 0, 8, 0, 8, 0, 8};
    private static final int[] SRC_BAND_X1 = {8, 16, 8, 16, 16, 16, 8, 16};
    private static final int[] SRC_BAND_Z0 = {0, 0, 0, 0, 8, 8, 8, 0};
    private static final int[] SRC_BAND_Z1 = {16, 8, 8, 16, 16, 16, 16, 8};

    /**
     * Unit M (q-superchunk-port-0417): per-direction boundary-band
     * hashes of {@code chunk}, captured at the same instant as the
     * unit J preHash snapshot (own-populate start) for
     * {@code ChunkSystem} to store. Entry {@code d} is the sections
     * hash restricted to the band facing neighbour {@code d}, or
     * {@code null} when that neighbour had not completed any populate
     * at snapshot time (its boundary writes have not arrived; the CSV
     * renders it as {@code none}, mirroring the other hash columns).
     */
    public static Long[] snapshotPreSrcHashes(Chunk chunk, ChunkSystem system) {
        Long[] out = new Long[8];
        int x = chunk.x;
        int z = chunk.z;
        for (int d = 0; d < 8; d++) {
            if (system == null
                    || system.populateCompletedNanos(x + SRC_DIR_DX[d], z + SRC_DIR_DZ[d]) < 0L) {
                out[d] = null;
            } else {
                out[d] = boundaryBandHash(chunk, d);
            }
        }
        return out;
    }

    /** FNV-1a 64 over one direction's boundary band: block state ids + per-cell light nibbles. */
    static long boundaryBandHash(Chunk chunk, int dir) {
        long h = 0xcbf29ce484222325L;
        int x0 = SRC_BAND_X0[dir];
        int x1 = SRC_BAND_X1[dir];
        int z0 = SRC_BAND_Z0[dir];
        int z1 = SRC_BAND_Z1[dir];
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int y = 0; y < sections.length; y++) {
            ExtendedBlockStorage section = sections[y];
            if (section == null) {
                h = mix(h, -1L);
                continue;
            }
            h = mix(h, y);
            byte[] blockLight = section.getBlockLight().getData();
            byte[] skyLight = section.getSkyLight().getData();
            for (int dy = 0; dy < 16; dy++) {
                for (int dz = z0; dz < z1; dz++) {
                    for (int dx = x0; dx < x1; dx++) {
                        IBlockState state = section.get(dx, dy, dz);
                        h = mix(h, Block.getStateId(state));
                        h = mix(h, nibble(blockLight, dx, dy, dz));
                        h = mix(h, nibble(skyLight, dx, dy, dz));
                    }
                }
            }
        }
        return h;
    }

    /** Vanilla NibbleArray layout: index = y<<8 | z<<4 | x, low nibble first. */
    private static int nibble(byte[] data, int dx, int dy, int dz) {
        if (data == null) {
            return -2;
        }
        int i = (dy << 8) | (dz << 4) | dx;
        int b = data[i >> 1] & 0xff;
        return (i & 1) == 0 ? (b & 0xf) : ((b >> 4) & 0xf);
    }

    private static String preSrcColumns(Long[] preSrcHash) {
        StringBuilder sb = new StringBuilder();
        for (int d = 0; d < 8; d++) {
            if (d > 0) {
                sb.append(',');
            }
            Long v = preSrcHash == null ? null : preSrcHash[d];
            sb.append(v == null ? "none" : Long.toHexString(v));
        }
        return sb.toString();
    }

    /** FNV-1a 64 over all sections: block state ids + light nibble arrays. */
    static long sectionsHash(Chunk chunk) {
        long h = 0xcbf29ce484222325L;
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        for (int y = 0; y < sections.length; y++) {
            ExtendedBlockStorage section = sections[y];
            if (section == null) {
                h = mix(h, -1L);
                continue;
            }
            h = mix(h, y);
            for (int dy = 0; dy < 16; dy++) {
                for (int dz = 0; dz < 16; dz++) {
                    for (int dx = 0; dx < 16; dx++) {
                        IBlockState state = section.get(dx, dy, dz);
                        h = mix(h, Block.getStateId(state));
                    }
                }
            }
            h = mixBytes(h, section.getBlockLight().getData());
            h = mixBytes(h, section.getSkyLight().getData());
        }
        return h;
    }

    private static long mix(long h, long v) {
        for (int i = 0; i < 8; i++) {
            h ^= (v >>> (i * 8)) & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static long mixBytes(long h, byte[] data) {
        if (data == null) {
            return mix(h, -2L);
        }
        for (byte b : data) {
            h ^= b & 0xffL;
            h *= 0x100000001b3L;
        }
        return h;
    }

    private static void writeRow(String row) throws IOException {
        synchronized (WRITE_LOCK) {
            BufferedWriter w = writer;
            if (w == null) {
                Path path = Paths.get(System.getProperty("superchunk.phaseTrace.file", "phase-trace.csv"));
                w = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                w.write("chunkX,chunkZ,saveNanos,sectionsHash,selfPopulated,"
                        + "srcSelfNanos,srcWestNanos,srcNorthNanos,srcNorthWestNanos,cascadePending,"
                        + "srcEastNanos,srcSouthNanos,srcSouthEastNanos,srcSouthWestNanos,srcNorthEastNanos,"
                        + "cascadePending3x3,populateHash,preHash,terrainHash,"
                        + "preSrcWestHash,preSrcNorthHash,preSrcNorthWestHash,preSrcEastHash,"
                        + "preSrcSouthHash,preSrcSouthEastHash,preSrcSouthWestHash,preSrcNorthEastHash,"
                        + "selfGenSeq,selfPopSeq,"
                        + "nbrGenSeqWest,nbrGenSeqNorth,nbrGenSeqNorthWest,nbrGenSeqEast,"
                        + "nbrGenSeqSouth,nbrGenSeqSouthEast,nbrGenSeqSouthWest,nbrGenSeqNorthEast,"
                        + "nbrPopSeqWest,nbrPopSeqNorth,nbrPopSeqNorthWest,nbrPopSeqEast,"
                        + "nbrPopSeqSouth,nbrPopSeqSouthEast,nbrPopSeqSouthWest,nbrPopSeqNorthEast,"
                        + "nbrStateWest,nbrStateNorth,nbrStateNorthWest,nbrStateEast,"
                        + "nbrStateSouth,nbrStateSouthEast,nbrStateSouthWest,nbrStateNorthEast,"
                        + "preCascadeDirMask\n");
                writer = w;
            }
            w.write(row);
            w.flush();
        }
    }

    private static long traceRows() {
        return ROWS.get();
    }

    private static long traceErrors() {
        return ERRORS.get();
    }
}
