package dev.superchunk.com.ishland.flowsched.structs;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.function.Predicate;

/**
 * A priority queue whose entries can be re-prioritised after insertion
 * (upstream {@code com.ishland.flowsched.structs.DynamicPriorityQueue},
 * ported 2026-12-13 as part of the FlowSched scheduler core).
 *
 * <p>Ordering: higher priority first; ties break by the optional
 * tie-break comparator supplied at construction (q-superchunk-port-0393,
 * re-landed on main by q-superchunk-port-0567: the scheduler passes a
 * holder-key order so equal-priority dispatch is a deterministic total
 * order, independent of insertion history), then by insertion sequence
 * (FIFO). Each item may be present at most once. {@link #updatePriority}
 * re-reads the priority from the caller and restores the heap invariant,
 * which is what makes the queue "dynamic": a holder whose ticket set
 * gained a higher-priority ticket while it sat in the ready queue is
 * served earlier without being removed and re-inserted by hand.
 *
 * <p>Not thread-safe; callers serialise access (the scheduler holds its
 * state lock around every queue operation).
 */
public final class DynamicPriorityQueue<T> {

    private static final class Node<T> {
        final T item;
        final long seq;
        int priority;
        int index;

        Node(T item, int priority, long seq) {
            this.item = item;
            this.priority = priority;
            this.seq = seq;
        }
    }

    private final ArrayList<Node<T>> heap = new ArrayList<>();
    private final IdentityHashMap<T, Node<T>> nodes = new IdentityHashMap<>();
    /** Equal-priority tie-break; null keeps pure FIFO ties. */
    private final Comparator<? super T> tieBreaker;
    private long nextSeq;

    public DynamicPriorityQueue() {
        this(null);
    }

    public DynamicPriorityQueue(Comparator<? super T> tieBreaker) {
        this.tieBreaker = tieBreaker;
    }

    public boolean offer(T item, int priority) {
        if (nodes.containsKey(item)) {
            return false;
        }
        Node<T> node = new Node<>(item, priority, nextSeq++);
        node.index = heap.size();
        heap.add(node);
        nodes.put(item, node);
        siftUp(node.index);
        return true;
    }

    public boolean contains(T item) {
        return nodes.containsKey(item);
    }

    public int size() {
        return heap.size();
    }

    public boolean isEmpty() {
        return heap.isEmpty();
    }

    /** Re-reads {@code item}'s priority; returns false when not queued. */
    public boolean updatePriority(T item, int priority) {
        Node<T> node = nodes.get(item);
        if (node == null) {
            return false;
        }
        if (node.priority == priority) {
            return true;
        }
        int old = node.priority;
        node.priority = priority;
        if (priority > old) {
            siftUp(node.index);
        } else {
            siftDown(node.index);
        }
        return true;
    }

    public boolean remove(T item) {
        Node<T> node = nodes.remove(item);
        if (node == null) {
            return false;
        }
        removeAt(node.index);
        return true;
    }

    /** Highest-priority item, or null when empty. */
    public T peek() {
        return heap.isEmpty() ? null : heap.get(0).item;
    }

    /** Removes and returns the highest-priority item, or null when empty. */
    public T poll() {
        if (heap.isEmpty()) {
            return null;
        }
        Node<T> top = heap.get(0);
        nodes.remove(top.item);
        removeAt(0);
        return top.item;
    }

    /**
     * Removes and returns the highest-priority item accepted by
     * {@code filter}, or null when no queued item matches. The scan is
     * linear over the heap array; the scheduler uses it to let worker
     * threads skip main-thread-only tasks (and vice versa) without a
     * second queue.
     */
    public T pollMatching(Predicate<T> filter) {
        Node<T> best = null;
        for (Node<T> node : heap) {
            if (filter.test(node.item) && (best == null || compare(node, best) < 0)) {
                best = node;
            }
        }
        if (best == null) {
            return null;
        }
        nodes.remove(best.item);
        removeAt(best.index);
        return best.item;
    }

    private void removeAt(int index) {
        int last = heap.size() - 1;
        Node<T> removed = heap.get(index);
        if (index != last) {
            Node<T> tail = heap.get(last);
            heap.set(index, tail);
            tail.index = index;
            heap.remove(last);
            // The swapped-in tail may belong either way.
            if (index > 0 && compare(tail, heap.get((index - 1) / 2)) < 0) {
                siftUp(index);
            } else {
                siftDown(index);
            }
        } else {
            heap.remove(last);
        }
        removed.index = -1;
    }

    private void siftUp(int index) {
        Node<T> node = heap.get(index);
        while (index > 0) {
            int parent = (index - 1) / 2;
            Node<T> p = heap.get(parent);
            if (compare(node, p) >= 0) {
                break;
            }
            heap.set(index, p);
            p.index = index;
            index = parent;
        }
        heap.set(index, node);
        node.index = index;
    }

    private void siftDown(int index) {
        Node<T> node = heap.get(index);
        int size = heap.size();
        for (;;) {
            int left = index * 2 + 1;
            if (left >= size) {
                break;
            }
            int right = left + 1;
            int smallest = left;
            if (right < size && compare(heap.get(right), heap.get(left)) < 0) {
                smallest = right;
            }
            // Children must be compared against the saved node, not
            // against the child moved up in the previous iteration.
            if (compare(heap.get(smallest), node) >= 0) {
                break;
            }
            Node<T> child = heap.get(smallest);
            heap.set(index, child);
            child.index = index;
            index = smallest;
        }
        heap.set(index, node);
        node.index = index;
    }

    /** Negative when {@code a} should be served before {@code b}. */
    private int compare(Node<T> a, Node<T> b) {
        if (a.priority != b.priority) {
            return Integer.compare(b.priority, a.priority);
        }
        if (this.tieBreaker != null && a.item != b.item) {
            int byTieBreak = this.tieBreaker.compare(a.item, b.item);
            if (byTieBreak != 0) {
                return byTieBreak;
            }
        }
        return Long.compare(a.seq, b.seq);
    }
}
