package dev.superchunk.com.ishland.flowsched.scheduler;

import java.util.concurrent.CompletableFuture;

/**
 * A single demand on a holder: advance to at least {@code target} with
 * the given {@code priority} (upstream
 * {@code com.ishland.flowsched.scheduler.ItemTicket}, adapted).
 *
 * <p>Tickets in this port are one-shot: the ticket's future completes
 * when the holder reaches the target status and the ticket is then
 * released automatically. Nothing keeps a holder advanced on its own —
 * continued advancement needs continued demand, and the downgrade sweep
 * is driven by the item's owner (in the chunk system: the provider tick,
 * when a chunk leaves {@code loadedChunks}).
 */
public final class ItemTicket<K, V, Ctx> {

    boolean prewarm;
    private final long id;
    private final ItemHolder<K, V, Ctx> holder;
    private final ItemStatus<K, V, Ctx> target;
    private final int priority;
    private final CompletableFuture<Void> future = new CompletableFuture<>();

    ItemTicket(long id, ItemHolder<K, V, Ctx> holder, ItemStatus<K, V, Ctx> target, int priority) {
        this.id = id;
        this.holder = holder;
        this.target = target;
        this.priority = priority;
    }

    public long id() {
        return this.id;
    }

    public ItemHolder<K, V, Ctx> holder() {
        return this.holder;
    }

    public ItemStatus<K, V, Ctx> target() {
        return this.target;
    }

    public int priority() {
        return this.priority;
    }

    /** Completes when the holder reaches {@link #target()}. */
    public CompletableFuture<Void> future() {
        return this.future;
    }

    void complete() {
        this.future.complete(null);
    }

    void completeExceptionally(Throwable t) {
        this.future.completeExceptionally(t);
    }

    @Override
    public String toString() {
        return "ItemTicket#" + this.id + "[->" + this.target + " @" + this.priority + "]";
    }
}
