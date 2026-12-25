package dev.superchunk.com.ishland.flowsched.structs;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DynamicPriorityQueueTest {

    @Test
    void pollsInPriorityOrderWithFifoTies() {
        DynamicPriorityQueue<String> queue = new DynamicPriorityQueue<>();
        queue.offer("low", 1);
        queue.offer("high-a", 10);
        queue.offer("mid", 5);
        queue.offer("high-b", 10);
        assertEquals("high-a", queue.poll());
        assertEquals("high-b", queue.poll());
        assertEquals("mid", queue.poll());
        assertEquals("low", queue.poll());
        assertNull(queue.poll());
    }

    @Test
    void tieBreakerOrdersEqualPrioritiesDeterministically() {
        // q-superchunk-port-0393 / 0567: with a tie-break comparator,
        // equal priorities dispatch in comparator order regardless of
        // the insertion sequence.
        DynamicPriorityQueue<String> queue =
                new DynamicPriorityQueue<>(java.util.Comparator.naturalOrder());
        queue.offer("c", 10);
        queue.offer("a", 10);
        queue.offer("b", 10);
        queue.offer("z-low", 1);
        assertEquals("a", queue.poll());
        assertEquals("b", queue.poll());
        assertEquals("c", queue.poll());
        assertEquals("z-low", queue.poll());
    }

    @Test
    void tieBreakerDoesNotOverridePriority() {
        DynamicPriorityQueue<String> queue =
                new DynamicPriorityQueue<>(java.util.Comparator.naturalOrder());
        queue.offer("a", 1);
        queue.offer("b", 2);
        assertEquals("b", queue.poll());
        assertEquals("a", queue.poll());
    }

    @Test
    void updatePriorityReordersQueuedItems() {
        DynamicPriorityQueue<String> queue = new DynamicPriorityQueue<>();
        queue.offer("a", 1);
        queue.offer("b", 2);
        queue.offer("c", 3);
        assertTrue(queue.updatePriority("a", 99));
        assertEquals("a", queue.poll());
        assertTrue(queue.updatePriority("c", 0));
        assertEquals("b", queue.poll());
        assertEquals("c", queue.poll());
        assertFalse(queue.updatePriority("missing", 5));
    }

    @Test
    void pollMatchingSkipsNonMatching() {
        DynamicPriorityQueue<String> queue = new DynamicPriorityQueue<>();
        queue.offer("main-1", 100);
        queue.offer("worker-1", 10);
        queue.offer("worker-2", 20);
        assertEquals("worker-2", queue.pollMatching(s -> s.startsWith("worker")));
        assertEquals("worker-1", queue.pollMatching(s -> s.startsWith("worker")));
        assertNull(queue.pollMatching(s -> s.startsWith("worker")));
        assertEquals("main-1", queue.poll());
    }

    @Test
    void removeAndDuplicateOffer() {
        DynamicPriorityQueue<String> queue = new DynamicPriorityQueue<>();
        assertTrue(queue.offer("a", 1));
        assertFalse(queue.offer("a", 2));
        queue.offer("b", 2);
        assertTrue(queue.remove("a"));
        assertFalse(queue.remove("a"));
        assertEquals(1, queue.size());
        assertEquals("b", queue.poll());
        assertTrue(queue.isEmpty());
    }

    /** Identity-keyed like the scheduler's holders; the queue keys items by identity. */
    private static final class Box {
        final int id;

        Box(int id) {
            this.id = id;
        }
    }

    @Test
    void heapInvariantUnderMixedOperations() {
        DynamicPriorityQueue<Box> queue = new DynamicPriorityQueue<>();
        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            Box box = new Box(i);
            boxes.add(box);
            queue.offer(box, (i * 37) % 50);
        }
        // Raise every third item to the top band.
        for (int i = 0; i < 200; i += 3) {
            assertTrue(queue.updatePriority(boxes.get(i), 1000 + i));
        }
        int prev = Integer.MAX_VALUE;
        int count = 0;
        Box item;
        while ((item = queue.poll()) != null) {
            int effective = (item.id % 3 == 0) ? 1000 + item.id : (item.id * 37) % 50;
            assertTrue(effective <= prev, "order violated at item " + item.id);
            prev = effective;
            count++;
        }
        assertEquals(200, count);
    }
}
