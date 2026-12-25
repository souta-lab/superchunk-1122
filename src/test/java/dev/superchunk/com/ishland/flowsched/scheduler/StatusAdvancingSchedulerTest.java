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
        volatile boolean dispatchGateOpen;
    }

    enum St implements ItemStatus<String, String, Ctx> {
        S0, S1, S2, S3;

        @Override
        public boolean isDispatchReady(Ctx ctx, ItemHolder<String, String, Ctx> holder) {
            // Dispatch-gate fixture (q-superchunk-port-0603): S3 of "gated"
            // stays undispatched until the context flag opens.
            return this != S3 || !"gated".equals(holder.getKey()) || ctx.dispatchGateOpen;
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
    void dispatchGateDefersFinalStageUntilItOpens() {
        // q-superchunk-port-0603: isDispatchReady is consulted at poll
        // time; a gated holder stays queued (not failed, not advanced)
        // and dispatches once the gate opens.
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("gated", St.S3, 10);
        pump(sched, ticket);
        assertFalse(ticket.future().isDone());
        assertEquals(St.S2, sched.getHolder("gated").getStatus());
        ctx.dispatchGateOpen = true;
        pump(sched, ticket);
        assertTrue(ticket.future().isDone() && !ticket.future().isCompletedExceptionally());
        assertEquals(St.S3, sched.getHolder("gated").getStatus());
        sched.shutdown();
    }

    @Test
    void nonFinalFilterSkipsFinalStageSteps() {
        // q-superchunk-port-0603: WORKER_NON_FINAL must not dispatch a
        // step into the lifecycle's final status, but still runs
        // earlier steps.
        Ctx ctx = new Ctx();
        ctx.dispatchGateOpen = true;
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticket = sched.addTicket("a", St.S3, 10);
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL));
        assertEquals(St.S1, sched.getHolder("a").getStatus());
        // Next step is S2 (main-thread only), so the worker filter finds nothing.
        assertFalse(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL));
        sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.MAIN);
        assertEquals(St.S2, sched.getHolder("a").getStatus());
        // Now the only step left advances to the final status S3: skipped.
        assertFalse(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.WORKER_NON_FINAL));
        assertFalse(ticket.future().isDone());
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
    void busyHolderSnapshotNamesGatedHolderAndUnmetDependency() {
        // q-superchunk-port-0549: pending= is busyHolderCount(); the
        // snapshot must say WHICH holder is busy and what it waits on,
        // so a leg can separate drain backlog from gated residue.
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticketB = sched.addTicket("b", St.S3, 10);
        pump(sched, ticketB);
        assertEquals(1, sched.busyHolderCount());
        List<String> snapshot = sched.busyHolderSnapshot();
        assertEquals(1, snapshot.size());
        String line = snapshot.get(0);
        assertTrue(line.contains("key=b"), line);
        assertTrue(line.contains("status=S2"), line);
        assertTrue(line.contains("target=S3"), line);
        assertTrue(line.contains("queued=false"), line);
        assertTrue(line.contains("unmetDeps=[a:needs S1 has ABSENT]"), line);

        ItemTicket<String, String, Ctx> ticketA = sched.addTicket("a", St.S1, 10);
        pump(sched, ticketA);
        pump(sched, ticketB);
        assertEquals(0, sched.busyHolderCount());
        assertTrue(sched.busyHolderSnapshot().isEmpty());
        sched.shutdown();
    }

    @Test
    void gateRecoversWhenDependencyHolderVanishesAndIsReadopted() {
        // q-superchunk-port-0531, audit q-0529 section 4: a holder queued
        // behind a dependency whose holder was downgraded away (the
        // populate-defer shape) must advance again once the dependency
        // key reappears via adopt — dependency satisfaction is keyed,
        // not holder-identity based.
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        ItemTicket<String, String, Ctx> ticketA = sched.addTicket("a", St.S1, 10);
        pump(sched, ticketA);
        assertEquals(St.S1, sched.getHolder("a").getStatus());

        // The dependency holder is downgraded away entirely.
        sched.downgradeToInitial("a");
        assertNull(sched.getHolder("a"));

        ItemTicket<String, String, Ctx> ticketB = sched.addTicket("b", St.S3, 10);
        pump(sched, ticketB);
        // b stalls at S2: its S3 gate needs a@S1 and no holder exists.
        assertFalse(ticketB.future().isDone());
        assertEquals(St.S2, sched.getHolder("b").getStatus());

        // The deferred chunk is re-adopted at the required status (the
        // submitPopulateAround re-demand path in ChunkSystem).
        sched.adopt("a", St.S1, "item-a");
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
    void equalPriorityTicketsDispatchInKeyOrder() {
        // Unit A (q-superchunk-port-0393, re-landed on main by
        // q-superchunk-port-0567): equal-priority dispatch must follow
        // the deterministic key total order, not insertion or hash
        // order, on the help path as well as the worker path.
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        sched.addTicket("c", St.S1, 10);
        sched.addTicket("a", St.S1, 10);
        sched.addTicket("b", St.S1, 10);
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertEquals(List.of("a:S1", "b:S1", "c:S1"), ctx.log);
        sched.shutdown();
    }

    @Test
    void suppliedKeyOrderGovernsEqualPriorityDispatch() {
        // The chunk system passes PopulateOrder (z-major) as the key
        // order; the scheduler must honour whatever total order it is
        // given rather than falling back to insertion sequence.
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = new StatusAdvancingScheduler<>(
                St.values(), ctx, 0, "test-sched-reversed",
                java.util.Comparator.<String>reverseOrder());
        sched.addTicket("a", St.S1, 10);
        sched.addTicket("b", St.S1, 10);
        sched.addTicket("c", St.S1, 10);
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertEquals(List.of("c:S1", "b:S1", "a:S1"), ctx.log);
        sched.shutdown();
    }

    @Test
    void keyOrderDoesNotOverridePriority() {
        Ctx ctx = new Ctx();
        StatusAdvancingScheduler<String, String, Ctx> sched = scheduler(ctx, 0);
        sched.addTicket("a", St.S1, 1);
        sched.addTicket("b", St.S1, 99);
        assertTrue(sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY));
        assertEquals(List.of("b:S1"), ctx.log);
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
}
