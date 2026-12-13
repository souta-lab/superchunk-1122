// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// 1.12.2 mapping: upstream element type ScheduledTick<T> (net.minecraft.world.ticks.ScheduledTick)
// has no 1.12.2 counterpart; the scheduled-tick element is net.minecraft.world.NextTickListEntry
// (non-generic), so the <T> type parameter is dropped and OrderedTickQueue now extends
// AbstractQueue<NextTickListEntry> directly. The order key upstream is ScheduledTick#subTickOrder();
// in 1.12.2 that is NextTickListEntry's private final tickEntryID (field_77178_g, assigned from the
// static nextTickEntryID counter in the constructor) - there is NO getter, hence the reflective
// accessor in superchunk$subTickOrder below. TODO(verify): replace the reflective read with a
// proper @Accessor mixin (e.g. NextTickListEntryAccessor#getTickEntryID) before wiring; the field
// name "tickEntryID" is the MCP dev name and will not resolve under obfuscated/SRG names in prod.
// Package note: task specifies dev.superchunk.lithium.scheduler (TerrainPrefetchPool actually lives
// in dev.superchunk.scheduler - unrelated class, kept in its own package as instructed).

package dev.superchunk.lithium.scheduler;

import it.unimi.dsi.fastutil.HashCommon;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.world.NextTickListEntry;

public class OrderedTickQueue extends AbstractQueue<NextTickListEntry> {
    private static final int INITIAL_CAPACITY = 16;
    private static final Comparator<NextTickListEntry> COMPARATOR = Comparator.comparingLong(OrderedTickQueue::superchunk$subTickOrder);

    // TODO(verify): reflective access to NextTickListEntry#tickEntryID (1.12.2: private final,
    // field_77178_g, no getter). Upstream equivalent: ScheduledTick#subTickOrder().
    private static volatile Field tickEntryIDField;

    private static long superchunk$subTickOrder(NextTickListEntry tick) {
        Field field = tickEntryIDField;
        if (field == null) {
            try {
                field = NextTickListEntry.class.getDeclaredField("tickEntryID");
                field.setAccessible(true);
            } catch (NoSuchFieldException | SecurityException e) {
                throw new IllegalStateException("TODO(verify): cannot access NextTickListEntry.tickEntryID (field_77178_g) reflectively; wire an @Accessor mixin instead", e);
            }
            tickEntryIDField = field;
        }
        try {
            return field.getLong(tick);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("TODO(verify): cannot read NextTickListEntry.tickEntryID", e);
        }
    }

    private NextTickListEntry[] arr;

    private int lastIndexExclusive;
    private int firstIndex;

    private long currentMaxSubTickOrder = Long.MIN_VALUE;
    private boolean isSorted;
    private NextTickListEntry unsortedPeekResult;

    @SuppressWarnings("unchecked")
    public OrderedTickQueue(int capacity) {
        this.arr = (NextTickListEntry[]) new NextTickListEntry[capacity];
        this.lastIndexExclusive = 0;
        this.isSorted = true;
        this.unsortedPeekResult = null;
        this.firstIndex = 0;
    }

    public OrderedTickQueue() {
        this(INITIAL_CAPACITY);
    }

    @Override
    public void clear() {
        Arrays.fill(this.arr, null);
        this.lastIndexExclusive = 0;
        this.firstIndex = 0;
        this.currentMaxSubTickOrder = Long.MIN_VALUE;
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    @Override
    public Iterator<NextTickListEntry> iterator() {
        if (this.isEmpty()) {
            return Collections.emptyIterator();
        }
        this.sort();
        return new Iterator<NextTickListEntry>() {
            int nextIndex = OrderedTickQueue.this.firstIndex;

            @Override
            public boolean hasNext() {
                return this.nextIndex < OrderedTickQueue.this.lastIndexExclusive;
            }

            @Override
            public NextTickListEntry next() {
                return OrderedTickQueue.this.arr[this.nextIndex++];
            }
        };
    }

    @Override
    public NextTickListEntry poll() {
        if (this.isEmpty()) {
            return null;
        }
        if (!this.isSorted) {
            this.sort();
        }
        NextTickListEntry nextTick;
        int polledIndex = this.firstIndex++;
        NextTickListEntry[] ticks = this.arr;
        nextTick = ticks[polledIndex];
        ticks[polledIndex] = null;
        return nextTick;
    }

    @Override
    public NextTickListEntry peek() {
        if (!this.isSorted) {
            return this.unsortedPeekResult;
        } else if (this.lastIndexExclusive > this.firstIndex) {
            return this.getTickAtIndex(this.firstIndex);
        }
        return null;
    }

    public boolean offer(NextTickListEntry tick) {
        if (this.lastIndexExclusive >= this.arr.length) {
            //todo remove consumed elements first
            this.arr = copyArray(this.arr, HashCommon.nextPowerOfTwo(this.arr.length + 1));
        }
        if (superchunk$subTickOrder(tick) <= this.currentMaxSubTickOrder) {
            //Set to unsorted instead of slowing down the insertion
            //This is rare but may happen in bulk
            //Sorting later needs O(n*log(n)) time, but it only needs to happen when unordered insertion needs to happen
            //Therefore it is better than n times log(n) time of the PriorityQueue that happens on ordered insertion too
            NextTickListEntry firstTick = this.isSorted ? this.size() > 0 ? this.arr[this.firstIndex] : null : this.unsortedPeekResult;
            this.isSorted = false;
            this.unsortedPeekResult = firstTick == null || superchunk$subTickOrder(tick) < superchunk$subTickOrder(firstTick) ? tick : firstTick;
        } else {
            this.currentMaxSubTickOrder = superchunk$subTickOrder(tick);
        }
        this.arr[this.lastIndexExclusive++] = tick;
        return true;
    }

    public int size() {
        return this.lastIndexExclusive - this.firstIndex;
    }

    private void handleCompaction(int size) {
        // Only compact the array if it is less than 50% filled
        if (this.arr.length > INITIAL_CAPACITY && size < this.arr.length / 2) {
            this.arr = copyArray(this.arr, size);
        } else {
            // Fill the unused array elements with nulls to release our references to the elements in it
            Arrays.fill(this.arr, size, this.arr.length, null);
        }

        this.firstIndex = 0;
        this.lastIndexExclusive = size;

        if (size == 0 || !this.isSorted) {
            this.currentMaxSubTickOrder = Long.MIN_VALUE;
        } else {
            NextTickListEntry tick = this.arr[size - 1];
            this.currentMaxSubTickOrder = tick == null ? Long.MIN_VALUE : superchunk$subTickOrder(tick);
        }
    }

    public void sort() {
        if (this.isSorted) {
            return;
        }
        this.removeNullsAndConsumed();
        Arrays.sort(this.arr, this.firstIndex, this.lastIndexExclusive, COMPARATOR);
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    public void removeNullsAndConsumed() {
        int src = this.firstIndex;
        int dst = 0;
        while (src < this.lastIndexExclusive) {
            NextTickListEntry orderedTick = this.arr[src];
            if (orderedTick != null) {
                this.arr[dst] = orderedTick;
                dst++;
            }
            src++;
        }
        this.handleCompaction(dst);
    }

    public NextTickListEntry getTickAtIndex(int index) {
        if (!this.isSorted) {
            throw new IllegalStateException("Unexpected access on unsorted queue!");
        }
        return this.arr[index];
    }

    public void setTickAtIndex(int index, NextTickListEntry tick) {
        if (!this.isSorted) {
            throw new IllegalStateException("Unexpected access on unsorted queue!");
        }
        this.arr[index] = tick;
    }

    @SuppressWarnings("unchecked")
    private static NextTickListEntry[] copyArray(NextTickListEntry[] src, int size) {
        final NextTickListEntry[] copy = new NextTickListEntry[Math.max(INITIAL_CAPACITY, size)];

        if (size != 0) {
            System.arraycopy(src, 0, copy, 0, Math.min(src.length, size));
        }

        return copy;
    }

    @Override
    public boolean isEmpty() {
        return this.lastIndexExclusive <= this.firstIndex;
    }
}
