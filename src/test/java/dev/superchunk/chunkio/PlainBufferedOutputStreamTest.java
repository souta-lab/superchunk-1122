package dev.superchunk.chunkio;

import org.junit.jupiter.api.Test;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PlainBufferedOutputStreamTest {

    @Test
    void matchesJdkBufferedOutputStreamChunkingAndBytes() throws IOException {
        RecordingStream jdkSink = new RecordingStream();
        RecordingStream plainSink = new RecordingStream();

        Random rng = new Random(0x5EED_1122L);
        try (BufferedOutputStream jdk = new BufferedOutputStream(jdkSink, PlainBufferedOutputStream.SIZE);
             PlainBufferedOutputStream plain = new PlainBufferedOutputStream(plainSink)) {
            for (int i = 0; i < 400; i++) {
                int mode = rng.nextInt(4);
                if (mode == 0) {
                    int b = rng.nextInt(256);
                    jdk.write(b);
                    plain.write(b);
                } else {
                    int len = switch (mode) {
                        case 1 -> rng.nextInt(64);
                        case 2 -> PlainBufferedOutputStream.SIZE;
                        default -> PlainBufferedOutputStream.SIZE + rng.nextInt(2048);
                    };
                    byte[] data = new byte[len];
                    rng.nextBytes(data);
                    jdk.write(data, 0, len);
                    plain.write(data, 0, len);
                }
            }
        }

        assertArrayEquals(jdkSink.allBytes(), plainSink.allBytes());
        assertEquals(jdkSink.chunkSizes, plainSink.chunkSizes);
    }

    private static final class RecordingStream extends ByteArrayOutputStream {
        final List<Integer> chunkSizes = new ArrayList<>();

        @Override
        public synchronized void write(int b) {
            chunkSizes.add(1);
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            chunkSizes.add(len);
            super.write(b, off, len);
        }

        byte[] allBytes() {
            return toByteArray();
        }
    }
}
