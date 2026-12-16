package dev.superchunk.worldgen;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructureSpatialIndexTest {

    @Test
    void chunkQueryOnlyVisitsItsCell() {
        StructureSpatialIndex<String> index = new StructureSpatialIndex<>();
        // Box inside chunk (0,0) only.
        assertTrue(index.addIfAbsent("a", 0, 0, 15, 15));
        // Box far away, cell (1,0) in chunk-cell space.
        assertTrue(index.addIfAbsent("b", 4096, 0, 4111, 15));
        assertEquals(List.of("a"), index.candidatesForChunk(0, 0));
        assertEquals(List.of("b"), index.candidatesForChunk(256, 0));
        assertTrue(index.candidatesForChunk(512, 512).isEmpty());
    }

    @Test
    void boxSpanningCellsIsFoundFromEachSide() {
        StructureSpatialIndex<String> index = new StructureSpatialIndex<>();
        // Crosses the cell boundary at block x=256 (chunk 16).
        index.addIfAbsent("wide", 240, 0, 271, 15);
        assertEquals(List.of("wide"), index.candidatesForChunk(15, 0));
        assertEquals(List.of("wide"), index.candidatesForChunk(16, 0));
    }

    @Test
    void negativeCoordinatesUseFloorCells() {
        StructureSpatialIndex<String> index = new StructureSpatialIndex<>();
        index.addIfAbsent("neg", -16, -16, -1, -1);
        assertEquals(List.of("neg"), index.candidatesForChunk(-1, -1));
        assertTrue(index.candidatesForChunk(0, 0).isEmpty());
    }

    @Test
    void removeAndReindex() {
        StructureSpatialIndex<String> index = new StructureSpatialIndex<>();
        index.addIfAbsent("a", 0, 0, 15, 15);
        index.remove("a", 0, 0, 15, 15);
        assertTrue(index.candidatesForChunk(0, 0).isEmpty());
        assertTrue(index.addIfAbsent("a", 4096, 0, 4111, 15));
        assertEquals(List.of("a"), index.candidatesForChunk(256, 0));
    }

    @Test
    void duplicatesAndNoBox() {
        StructureSpatialIndex<String> index = new StructureSpatialIndex<>();
        assertTrue(index.addIfAbsent("a", 0, 0, 15, 15));
        assertFalse(index.addIfAbsent("a", 0, 0, 15, 15));
        assertTrue(index.addNoBoxIfAbsent("nb"));
        // No-box entries are returned for every chunk, like a vanilla full scan.
        assertTrue(index.candidatesForChunk(999, 999).contains("nb"));
        assertEquals(2, index.indexedCount());
    }
}
