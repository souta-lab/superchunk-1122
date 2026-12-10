package dev.superchunk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SuperChunkDiagLeadTest {

    @Test
    void leadBucketsMatchRegisteredBoundaries() {
        assertEquals(0, SuperChunkDiag.leadBucket(0));
        assertEquals(0, SuperChunkDiag.leadBucket(99));
        assertEquals(1, SuperChunkDiag.leadBucket(100));
        assertEquals(2, SuperChunkDiag.leadBucket(300));
        assertEquals(3, SuperChunkDiag.leadBucket(600));
        assertEquals(4, SuperChunkDiag.leadBucket(1200));
        assertEquals(5, SuperChunkDiag.leadBucket(1800));
        assertEquals(6, SuperChunkDiag.leadBucket(2400));
        assertEquals(7, SuperChunkDiag.leadBucket(3000));
        assertEquals(7, SuperChunkDiag.leadBucket(60_000));
    }
}
