package dev.superchunk.chunkio;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * A buffered output stream without synchronization, for a single thread writing one chunk.
 *
 * <p>Ported directly from upstream SuperChunk ({@code dev.superchunk.chunkio.PlainBufferedOutputStream}).
 * Replaces {@link java.io.BufferedOutputStream} on chunk NBT serialization paths where lock acquisition
 * occurs thousands of times per chunk, while preserving the exact flush/chunking boundaries so the
 * compressed output bytes are bit-identical.
 *
 * <p>1.12.2 wiring note (q-superchunk-port-0220): this class extends
 * {@link BufferedOutputStream} (every method of which it overrides, with its
 * own buffer) solely so the {@code RegionFileMixin} {@code @Redirect} of the
 * {@code new BufferedOutputStream(...)} inside
 * {@code RegionFile.getChunkDataOutputStream} can substitute it where vanilla
 * expects a {@code BufferedOutputStream} on the stack. The superclass buffer
 * allocated by {@code super(out)} is never written through.
 */
public final class PlainBufferedOutputStream extends BufferedOutputStream {

    /** Matches {@link java.io.BufferedOutputStream}'s default 8 KiB buffer size. */
    public static final int SIZE = 8192;

    private final OutputStream out;
    private final byte[] buf = new byte[SIZE];
    private int count;

    public PlainBufferedOutputStream(OutputStream out) {
        super(out);
        this.out = out;
    }

    private void flushBuffer() throws IOException {
        if (this.count > 0) {
            this.out.write(this.buf, 0, this.count);
            this.count = 0;
        }
    }

    @Override
    public void write(int b) throws IOException {
        if (this.count >= SIZE) {
            this.flushBuffer();
        }
        this.buf[this.count++] = (byte) b;
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (len >= SIZE) {
            this.flushBuffer();
            this.out.write(b, off, len);
            return;
        }
        if (len > SIZE - this.count) {
            this.flushBuffer();
        }
        System.arraycopy(b, off, this.buf, this.count, len);
        this.count += len;
    }

    @Override
    public void flush() throws IOException {
        this.flushBuffer();
        this.out.flush();
    }

    @Override
    public void close() throws IOException {
        Throwable failure = null;
        try {
            this.flush();
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            if (failure == null) {
                this.out.close();
            } else {
                try {
                    this.out.close();
                } catch (Throwable t) {
                    failure.addSuppressed(t);
                }
            }
        }
    }
}
