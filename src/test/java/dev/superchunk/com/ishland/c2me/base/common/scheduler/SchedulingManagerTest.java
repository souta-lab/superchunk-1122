package dev.superchunk.com.ishland.c2me.base.common.scheduler;

import dev.superchunk.com.ishland.c2me.base.common.scheduler.SchedulingManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SchedulingManagerTest {

    @Test
    void ringPriorityIsDistanceScaledAndCappedBelowPopulate() {
        int radius = 10;
        int centre = SchedulingManager.ringPriority(1, radius);
        int edge = SchedulingManager.ringPriority(radius, radius);
        assertTrue(centre > edge, "nearer ring chunks must schedule first");
        assertEquals(SchedulingManager.PRIORITY_RING_BASE, edge);
        assertTrue(centre < SchedulingManager.PRIORITY_POPULATE,
                "ring work must stay below populate priority");
        // Even a huge radius never reaches populate priority.
        assertTrue(SchedulingManager.ringPriority(0, 1000) < SchedulingManager.PRIORITY_POPULATE);
        // Demand outranks populate outranks ring base.
        assertTrue(SchedulingManager.PRIORITY_DEMAND > SchedulingManager.PRIORITY_POPULATE);
        assertTrue(SchedulingManager.PRIORITY_POPULATE > SchedulingManager.PRIORITY_RING_BASE);
    }
}
