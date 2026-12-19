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
            String row = x + "," + z + "," + saveNanos + "," + Long.toHexString(hash) + ","
                    + (chunk.isTerrainPopulated() ? 1 : 0) + ","
                    + self + "," + west + "," + north + "," + northWest + ","
                    + (pending ? 1 : 0) + ","
                    + east + "," + south + "," + southEast + "," + southWest + "," + northEast + ","
                    + (pending3x3 ? 1 : 0) + ","
                    + (populateHash == null ? "none" : Long.toHexString(populateHash)) + ","
                    + (preHash == null ? "none" : Long.toHexString(preHash)) + ","
                    + (terrainHash == null ? "none" : Long.toHexString(terrainHash)) + "\n";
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
     * Unit H (q-superchunk-port-0408): sections hash of {@code chunk} at
     * its own populate completion, for {@code ChunkSystem} to store.
     * Same hash function as the save-time {@code sectionsHash} column so
     * the two are directly comparable.
     */
    public static long snapshotHashAtPopulate(Chunk chunk) {
        return sectionsHash(chunk);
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
                        + "cascadePending3x3,populateHash,preHash,terrainHash\n");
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
