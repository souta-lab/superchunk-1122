package dev.superchunk.notickvd.common;

import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * q-superchunk-port-0277: filtering iterator over the block-tick polling
 * iterable of {@code WorldServer#updateBlocks}. Chunks that are no-tick
 * only (loader-held, no player entry — see {@link NoTickChunkStatus}) are
 * skipped, which removes them from chunk onTick, weather effects, and the
 * random block tick loop in one seat, exactly the upstream
 * ServerBlockTicking separation. Lives outside the mixin class because
 * mixin methods cannot carry anonymous/inner classes into the target.
 */
public final class FilteredChunkIterator implements Iterator<Chunk> {

    private final Iterator<Chunk> delegate;
    private final World world;
    private Chunk next;
    private boolean fetched;

    public FilteredChunkIterator(Iterator<Chunk> delegate, World world) {
        this.delegate = delegate;
        this.world = world;
    }

    @Override
    public boolean hasNext() {
        if (!this.fetched) {
            advance();
        }
        return this.next != null;
    }

    @Override
    public Chunk next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        Chunk result = this.next;
        this.next = null;
        this.fetched = false;
        return result;
    }

    private void advance() {
        this.fetched = true;
        this.next = null;
        while (this.delegate.hasNext()) {
            Chunk chunk = this.delegate.next();
            if (!NoTickChunkStatus.isNoTickOnly(this.world, chunk.x, chunk.z)) {
                this.next = chunk;
                return;
            }
        }
    }
}
