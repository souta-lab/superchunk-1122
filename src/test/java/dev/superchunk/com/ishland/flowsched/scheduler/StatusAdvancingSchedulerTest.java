package dev.superchunk.com.ishland.flowsched.scheduler;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class StatusAdvancingSchedulerTest {

    /** Recording context: upgrades append "key:STATUS" to the log; failure injection per status. */
    static final class Ctx {
        final List<String> log = new CopyOnWriteArrayList<>();
        final AtomicBoolean failS1Once = new AtomicBoolean();
        volatile boolean abortS1;
    }

    enum St implements ItemStatus<String, String, Ctx> {
        S0, S1, S2, S3;

        @Override
        public String toString() {
            return this == S1 ? "BASE" : this == S3 ? "POPULATED" : name();
        }

        @Override
        @SuppressWarnings("unchecked")
        public ItemStatus<String, String, Ctx>[] getAllStatuses() {
            return (ItemStatus<String, String, Ctx>[]) (ItemStatus<?, ?, ?>[]) values();
        }

        @Override
        public CompletableFuture<Void> upgradeToThis(Ctx ctx, ItemHolder<String, String, Ctx> holder) {
            if (this == S1 && ctx.abortS1) {
                return CompletableFuture.failedFuture(new StatusAbortException("gone"));
            }
            if (this == S1 && ctx.failS1Once.compareAndSet(true, false)) {
                return CompletableFuture.failedFuture(new IllegalStateException("boom"));
            }
            ctx.log.add(holder.getKey() + ":" + this.name());
            if (holder.getItem().get() == null) {
                holder.getItem().set("item-" + holder.getKey());
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public boolean requiresMainThread() {
            return this == S2;
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyStatusPair<String, String, Ctx>[] getDependencies(ItemHolder<String, String, Ctx> holder) {
            if (this == S3 && "b".equals(holder.getKey())) {
                return new KeyStatusPair[]{new KeyStatusPair<>("a", S1)};
            }
            return EMPTY_DEPENDENCIES;
        }
    }

    private static StatusAdvancingScheduler<String, String, Ctx> scheduler(Ctx ctx, int workers) {
        return new StatusAdvancingScheduler<>(St.values(), ctx, workers, "test-sched");
    }

    /** Helps (any task) and drains main tasks until the ticket settles or the budget runs out. */
    private static void pump(StatusAdvancingScheduler<String, String, Ctx> sched, ItemTicket<String, String, Ctx> ticket) {
        for (int i = 0; i < 10_000 && !ticket.future().isDone(); i++) {
            boolean progressed = sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY);
            if (!progressed) {
                break;
            }
        }
    }

    @Test
    void advancesThroughWorkerAndMainStages() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S2, 10);
        pump(sched, ticket);
        assertTrue(ticket.future().isDone() && !ticket.future().isCompletedExceptionally());
        assertEquals(St.S2, sched.getHolder("a").getStatus());
        assertEquals(List.of("a:S1", "a:S2"), ctx.log);
        sched.shutdown();
    }

    @Test
    void alreadySatisfiedTicketCompletesImmediately() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> first = sched.addTicket("a", St.S1, 10);
        pump(sched, first);
        ItemTicket<String, String, Ctx> second = sched.addTicket("a", St.S1, 10);
        assertTrue(second.future().isDone() && !second.future().isCompletedExceptionally());
        sched.shutdown();
    }

    @Test
    void dependencyGatesAdvancementUntilNeighbourReachesStatus() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticketB = sched.addTicket("b", St.S3, 10);
        pump(sched, ticketB);
        // b reached S2 (main stage) but S3 is gated on a@S1, which has no holder yet.
        assertFalse(ticketB.future().isDone());
        assertEquals(St.S2, sched.getHolder("b").getStatus());

        ItemTicket<String, String, Ctx> ticketA = sched.addTicket("a", St.S1, 10);
        pump(sched, ticketA);
        assertTrue(ticketA.future().isDone());
        pump(sched, ticketB);
        assertTrue(ticketB.future().isDone() && !ticketB.future().isCompletedExceptionally());
        assertEquals(St.S3, sched.getHolder("b").getStatus());
        sched.shutdown();
    }

    @Test
    void failureFailsTicketAndNewTicketRetries() {
        Ctx ctx = new Ctx();
        ctx.failS1Once.set(true);
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S1, 10);
        pump(sched, ticket);
        assertTrue(ticket.future().isCompletedExceptionally());
        // A ticketless holder back at the initial status is dropped;
        // the retry arrives as a fresh ticket on a fresh holder.
        assertNull(sched.getHolder("a"));

        ItemTicket<String, String, Ctx> retry = sched.addTicket("a", St.S1, 10);
        pump(sched, retry);
        assertTrue(retry.future().isDone() && !retry.future().isCompletedExceptionally());
        assertEquals(St.S1, sched.getHolder("a").getStatus());
        sched.shutdown();
    }

    @Test
    void abortDowngradesAndClearsItem() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ok = sched.addTicket("a", St.S1, 10);
        pump(sched, ok);
        assertEquals("item-a", sched.getHolder("a").getItem().get());

        ctx.abortS1 = true;
        // Force a re-advancement attempt: downgrade first, then demand again with abort armed.
        sched.downgradeToInitial("a");
        assertNull(sched.getHolder("a"));
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S1, 10);
        pump(sched, ticket);
        assertTrue(ticket.future().isCompletedExceptionally());
        ExecutionException ee = assertThrows(ExecutionException.class, () -> ticket.future().get());
        assertInstanceOf(StatusAbortException.class, ee.getCause());
        // Holder dropped after abort (ticketless at initial status).
        assertNull(sched.getHolder("a"));
        sched.shutdown();
    }

    @Test
    void downgradeToInitialDropsSettledHolder() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S2, 10);
        pump(sched, ticket);
        assertEquals(St.S2, sched.getHolder("a").getStatus());
        sched.downgradeToInitial("a");
        assertNull(sched.getHolder("a"));
        sched.shutdown();
    }

    @Test
    void higherPriorityTicketIsDispatchedFirst() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        sched.addTicket("low", St.S1, 1);
        sched.addTicket("high", St.S1, 99);
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.WORKER));
        assertEquals(List.of("high:S1"), ctx.log);
        sched.shutdown();
    }

    @Test
    void workerPoolAdvancesWithoutHelping() throws Exception {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 2);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S1, 10);
        ticket.future().get(10, TimeUnit.SECONDS);
        assertEquals(St.S1, sched.getHolder("a").getStatus());
        // Main-only stage is never run by workers.
        ItemTicket<String, String, Ctx> mainTicket = sched.addTicket("a", St.S2, 10);
        assertEquals(1, sched.drainMainTasks(4));
        mainTicket.future().get(10, TimeUnit.SECONDS);
        sched.shutdown();
    }

    @Test
    void adoptRaisesStatusAndEvictSettledBoundsCache() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        sched.adopt("x", St.S1, "item-x");
        assertEquals(St.S1, sched.getHolder("x").getStatus());
        sched.adopt("y", St.S1, "item-y");
        sched.adopt("z", St.S1, "item-z");
        int evicted = sched.evictSettled(1, h -> h.getStatus() == St.S1);
        assertEquals(2, evicted);
        assertNotNull(sched.getHolder("x"));
        assertNull(sched.getHolder("y"));
        assertNull(sched.getHolder("z"));
        sched.shutdown();
    }

    @Test
    void prewarmOrderAndGates() {
        Ctx ctx = new Ctx();
        var sched = scheduler(ctx, 0);
        var worker = StatusAdvancingScheduler.TaskFilter.WORKER;
        PrewarmProbe.drain();
        sched.adopt("b", St.S2, "b");
        sched.addTicket("b", St.S3, 50);
        sched.adopt("main", St.S1, "main");
        sched.addTicket("main", St.S2, 100);
        assertFalse(sched.executeOneReadyTask(worker));
        sched.adopt("a", St.S1, "a");
        sched.addPrewarm("cold", St.S1, PrewarmProbe.PRIORITY);
        sched.addPrewarm("hot", St.S1, PrewarmProbe.PRIORITY);
        sched.addTicket("hot", St.S2, 100);
        for (int i = 0; i < 3; i++) assertTrue(sched.executeOneReadyTask(worker));
        boolean a = PrewarmProbe.PRIORITY == 99;
        assertEquals(List.of("hot:S1", a ? "cold:S1" : "b:S3", a ? "b:S3" : "cold:S1"), ctx.log);
        assertFalse(sched.executeOneReadyTask(worker));
        if (PrewarmProbe.ON) {
            for (int i = 20; i > 0; i--) PrewarmProbe.owner(i);
            String result = PrewarmProbe.drain();
            assertTrue(result.contains("issued=2 conflicts=" + (a ? 1 : 0) + " executions=1"), result);
            assertTrue(result.endsWith("ownerN=20 ownerP95Ns=19"), result);
        }
        sched.shutdown();
    }
}
