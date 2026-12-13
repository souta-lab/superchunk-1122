package dev.superchunk.com.ishland.flowsched.scheduler;

import dev.superchunk.diag.SchedStats;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.LongAdder;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Verifies the q-0279 wiring: scheduler events actually increment the
 * SchedStats counters. Self-skips unless the test JVM runs with
 * {@code -Dsuperchunk.debug.schedStats=true} (the counters are only
 * fed when {@link SchedStats#ENABLED}).
 */
class SchedStatsWiringTest {

    enum St implements ItemStatus<String, String, Object> {
        S0, S1, S2;

        @Override
        @SuppressWarnings("unchecked")
        public ItemStatus<String, String, Object>[] getAllStatuses() {
            return (ItemStatus<String, String, Object>[]) (ItemStatus<?, ?, ?>[]) values();
        }

        @Override
        public CompletableFuture<Void> upgradeToThis(Object ctx, ItemHolder<String, String, Object> holder) {
            if (holder.getItem().get() == null) {
                holder.getItem().set("item-" + holder.getKey());
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public boolean requiresMainThread() {
            return false;
        }

        @Override
        @SuppressWarnings("unchecked")
        public KeyStatusPair<String, String, Object>[] getDependencies(ItemHolder<String, String, Object> holder) {
            if (this == S2 && "b".equals(holder.getKey())) {
                return new KeyStatusPair[]{new KeyStatusPair<>("a", S1)};
            }
            return EMPTY_DEPENDENCIES;
        }
    }

    private static long count(int what) throws Exception {
        Field f = SchedStats.class.getDeclaredField("COUNTS");
        f.setAccessible(true);
        return ((LongAdder[]) f.get(null))[what].sum();
    }

    @Test
    void schedulerEventsFeedCounters() throws Exception {
        assumeTrue(SchedStats.ENABLED, "requires -Dsuperchunk.debug.schedStats=true");

        long enqueue0 = count(SchedStats.ENQUEUE);
        long advance0 = count(SchedStats.TICK_ADVANCE);
        long remove0 = count(SchedStats.TICKET_REMOVE);
        long dirty0 = count(SchedStats.MARK_DIRTY);
        long context0 = count(SchedStats.CONTEXT);
        long downgrade0 = count(SchedStats.TICK_DOWNGRADE);
        long cleanup0 = count(SchedStats.TICK_CLEANUP);
        long depAdd0 = count(SchedStats.DEP_ADD);

        StatusAdvancingScheduler<String, String, Object> sched =
                new StatusAdvancingScheduler<>(St.values(), new Object(), 0, "stats-test");
        try {
            ItemTicket<String, String, Object> ticketB = sched.addTicket("b", St.S2, 10);
            ItemTicket<String, String, Object> ticketA = sched.addTicket("a", St.S1, 10);
            for (int i = 0; i < 10_000 && (!ticketA.future().isDone() || !ticketB.future().isDone()); i++) {
                if (!sched.executeOneReadyTask(StatusAdvancingScheduler.TaskFilter.ANY)) {
                    break;
                }
            }
            ticketA.future().get();
            ticketB.future().get();

            // Downgrade path: fresh ticket, then owner downgrade before it settles.
            sched.addTicket("c", St.S2, 5);
            sched.downgradeToInitial("c");
        } finally {
            sched.shutdown();
        }

        assertTrue(count(SchedStats.ENQUEUE) > enqueue0, "ENQUEUE must fire on ready-queue offers");
        assertTrue(count(SchedStats.TICK_ADVANCE) > advance0, "TICK_ADVANCE must fire on successful upgrades");
        assertTrue(count(SchedStats.TICKET_REMOVE) > remove0, "TICKET_REMOVE must fire for satisfied/downgraded tickets");
        assertTrue(count(SchedStats.MARK_DIRTY) > dirty0, "MARK_DIRTY must fire");
        assertTrue(count(SchedStats.CONTEXT) > context0, "CONTEXT must fire per advancement execution");
        assertTrue(count(SchedStats.DEP_ADD) > depAdd0, "DEP_ADD must fire for the b->a dependency registration");
        assertTrue(count(SchedStats.TICK_DOWNGRADE) > downgrade0, "TICK_DOWNGRADE must fire on owner downgrade");
        assertTrue(count(SchedStats.TICK_CLEANUP) > cleanup0, "TICK_CLEANUP must fire when a holder is dropped");
    }
}
