package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/** The time limit of the terrain pass per tick (1.30.0). */
class TimeBudgetTest {
    private long now;
    private final TimeBudget time = new TimeBudget(() -> now);

    @Test
    void givenUnitsOfRandomCost_whenThePassAsksBeforeEachUnit_thenATickNeverRunsLongerThanTheLimitPlusOneUnit() {
        SplittableRandom random = new SplittableRandom(7);
        for (int tick = 0; tick < 10_000; tick++) {
            long limit = 200_000 + random.nextInt(4_000_000);
            long maxUnit = 1 + random.nextInt(500_000);
            time.start(limit);
            long start = now, longest = 0;
            int units = 0;
            while (time.more(0)) {
                long unit = 1 + random.nextLong(maxUnit);
                longest = Math.max(longest, unit);
                now += unit;
                units++;
            }
            assertTrue(units >= 1, "at least one unit per tick");
            assertTrue(now - start < limit + longest, "tick " + tick + ": " + (now - start) + " ns for a limit of " + limit + " and units up to " + longest);
        }
    }

    @Test
    void givenQueuedChanges_whenTheirMeasuredCostIsReserved_thenTheTickWithTheirWriteAndApplyStaysWithinTheLimit() {
        // a change costs 30 us to write at the end of the tick and 50 us to apply at the start of the next
        for (int i = 0; i < 50; i++) {
            time.measuredWrite(30_000L * 10, 10);
            time.measuredApply(50_000L * 10, 10);
        }
        time.start(1_000_000);
        int queued = 0;
        long start = now;
        while (time.more(queued)) {
            now += 5_000;          // the visit itself
            queued++;              // ... queues a change
        }
        long tick = now - start + queued * 80_000L;
        assertTrue(tick < 1_000_000 + 5_000 + 80_000 + 2_000, "visits + write + apply = " + tick);
        assertEquals(12, queued, "1 ms holds about 12 visits of 5 us whose changes cost 80 us");
    }

    @Test
    void givenNoLimit_whenAsked_thenTheCountsAloneDecide() {
        time.start(0);
        assertFalse(time.on());
        now += 1_000_000_000L;
        assertTrue(time.more(10_000));
        assertTrue(time.moreWithin(10_000, 0.25));
    }

    @Test
    void givenTheFrostShare_whenAQuarterOfTheLimitIsUsed_thenTheFrostStopsButTheSnowMayGoOn() {
        time.start(1_000_000);
        now += 250_000;
        assertFalse(time.moreWithin(0, 0.25));
        assertTrue(time.more(0));
    }
}
