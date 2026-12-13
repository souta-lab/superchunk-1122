package dev.superchunk.chunkio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class ExistingRegionFilesTest {

    @TempDir
    Path tempDir;

    @Test
    void readFromNeverWrittenRegionReturnsNullAndCreatesNothing() {
        File worldDir = tempDir.toFile();
        assertNull(ExistingRegionFiles.openChunkForRead(worldDir, 3, -7));
        // The whole point: a pure read must not create the region directory or file.
        assertFalse(Files.exists(tempDir.resolve("region")));
    }
}
