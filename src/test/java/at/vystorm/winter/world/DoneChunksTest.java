package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Done chunks and the time budget (1.30.0, {@code performance.max-millis-per-tick}) on top of the walk of 1.27-1.29:
 * a chunk where a full round changed nothing leaves the round until something wakes it; 0 ms keeps the old counts;
 * the frost keeps its reserved share.
 */
class DoneChunksTest {
    /** A chunk whose landscape columns each still want {@code want[column]} changes. */
    static final class Chunk {
        final int[] want = new int[256];
        int records;
        boolean pending;
        int visits;
        boolean shortRays;
    }

    static final class Scene {
        final List<Chunk> chunks = new ArrayList<>();
        final ChunkRounds<Chunk> rounds = new ChunkRounds<>();
        Chunk add(Chunk c) { chunks.add(c); rounds.add(c); return c; }
        void run(ChunkRounds.Budget budget) {
            rounds.run(budget, true, new ChunkRounds.Chunks<>() {
                @Override public boolean loaded(Chunk c) { return true; }
                @Override public int nextActive(Chunk c, int from) { return -1; }
                @Override public boolean samples(Chunk c) { return true; }
                @Override public int records(Chunk c) { return c.records; }
                @Override public boolean pending(Chunk c) { return c.pending; }
            }, new ChunkRounds.Work<>() {
                Chunk last;
                @Override public boolean landscape(Chunk c, int turn) {
                    last = c;
                    c.visits++;
                    int column = (turn / 2) % 256;
                    if (c.want[column] > 0) { c.want[column]--; return true; }
                    return false;
                }
                @Override public boolean record(Chunk c, int index) { return false; }
                @Override public boolean incomplete() { return last != null && last.shortRays; }
            });
        }
        void run(PassBudget b) { run(ChunkRounds.snow(b)); }
    }

    static PassBudget wide(PassBudget b) {
        b.tick(512, 1, 100_000, 8192);
        return b;
    }

    @Test
    void aChunkIsDoneAfterAFullRoundWithoutChangeAndThenCostsNothing() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk c = s.add(new Chunk());
        c.want[3] = 2;
        PassBudget b = new PassBudget();
        for (int t = 0; t < 10 && !s.rounds.settled(c); t++) s.run(wide(b));
        assertTrue(s.rounds.settled(c), "settled");
        assertEquals(0, c.want[3], "its work was done first");
        // two changes, then a full clean round of 512 visits (every column twice, two visits per column)
        int at = c.visits;
        assertTrue(at >= ChunkRounds.need(0) && at <= ChunkRounds.need(0) + 2 * 256 + 8, "visits " + at);
        assertEquals(0, s.rounds.size());
        assertEquals(1, s.rounds.known());
        s.run(wide(b));
        assertEquals(at, c.visits, "a done chunk is not visited");
    }

    @Test
    void aChunkWithAChangeStillWaitingOrRaysCutShortIsNeverDone() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk waiting = s.add(new Chunk());
        waiting.pending = true;
        Chunk rays = s.add(new Chunk());
        rays.shortRays = true;
        PassBudget b = new PassBudget();
        for (int t = 0; t < 5; t++) s.run(wide(b));
        assertFalse(s.rounds.settled(waiting));
        assertFalse(s.rounds.settled(rays));
        waiting.pending = false;
        rays.shortRays = false; // the deferred visit now has its fresh tick's rays
        for (int t = 0; t < 5; t++) s.run(wide(b));
        assertTrue(s.rounds.settled(waiting));
    }

    @Test
    void aBlockChangeNextToADoneChunkWakesItAndItNeedsAWholeCleanRoundAgain() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk c = s.add(new Chunk());
        PassBudget b = new PassBudget();
        s.run(wide(b));
        assertTrue(s.rounds.settled(c));
        // A block at x = 14 in chunk 0, z = 8: with the snow reach of 6 blocks chunk 1 (x 16..31) sees it, chunk -1 not.
        assertArrayEquals(new int[]{0, 1, 0, 0}, WinterTerrain.chunkSpan(14, 8, 6));
        assertArrayEquals(new int[]{0, 0, 0, 0}, WinterTerrain.chunkSpan(8, 8, 6), "the middle of a chunk wakes only that chunk");
        s.rounds.wake(c);
        assertFalse(s.rounds.settled(c));
        assertEquals(1, s.rounds.size());
        c.want[100] = 1;
        int before = c.visits;
        s.run(wide(b));
        assertTrue(s.rounds.settled(c));
        assertEquals(0, c.want[100]);
        assertTrue(c.visits - before >= ChunkRounds.need(0), "a whole clean round after the change");
    }

    @Test
    void newInputsWakeEveryChunkAndChangedRecordCountsRestartTheRound() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk a = s.add(new Chunk()), b2 = s.add(new Chunk());
        PassBudget b = new PassBudget();
        s.run(wide(b));
        assertEquals(2, s.rounds.settledCount());
        s.rounds.wakeAll();
        assertEquals(0, s.rounds.settledCount());
        assertEquals(2, s.rounds.size());
        // records = 400: a clean round is 800 visits
        a.records = 400;
        b2.records = 400;
        b.tick(512, 1, 2 * 700, 8192);
        s.run(b);
        assertEquals(0, s.rounds.settledCount(), "700 clean visits each are not a round of 800");
        s.run(wide(b));
        assertEquals(2, s.rounds.settledCount());
    }

    @Test
    void anUnloadedDoneChunkIsForgottenAndComesBackWithWorkWhenItLoads() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk c = s.add(new Chunk());
        s.run(wide(new PassBudget()));
        assertTrue(s.rounds.settled(c));
        s.rounds.remove(c);
        assertEquals(0, s.rounds.known());
        s.rounds.add(c);
        assertFalse(s.rounds.settled(c));
        assertEquals(1, s.rounds.size());
    }

    @Test
    void switchingTheDoneMarksOffWakesEveryChunkAndTheWalkIsTheOldOne() {
        Scene s = new Scene();
        s.rounds.settling(true);
        Chunk c = s.add(new Chunk());
        s.run(wide(new PassBudget()));
        assertTrue(s.rounds.settled(c));
        s.rounds.settling(false);
        assertEquals(1, s.rounds.size());
        PassBudget b = new PassBudget();
        for (int t = 0; t < 5; t++) s.run(wide(b));
        assertFalse(s.rounds.settled(c), "without done-marks a chunk is visited forever, as up to 1.29");
    }

    @Test
    void maxMillisZeroKeepsTheFixedCountsAndTheShippedCountsAreNoCapWithTheTimeBudget() {
        // max-millis-per-tick: 0 -> the counts exactly as configured (times the clock's boost), as up to 1.29
        assertArrayEquals(new int[]{96, 16, 20}, WinterTerrain.passCounts(false, true, 96, 16, 20, 1));
        assertArrayEquals(new int[]{768, 128, 20}, WinterTerrain.passCounts(false, true, 96, 16, 20, 8));
        assertArrayEquals(new int[]{8192, 512, 20}, WinterTerrain.passCounts(false, false, 4096, 300, 20, 4), "capped as before");
        // time budget on: the shipped counts set no cap, other counts stay upper bounds
        assertArrayEquals(new int[]{8192, 512, 1}, WinterTerrain.passCounts(true, true, 96, 16, 20, 1));
        assertArrayEquals(new int[]{60, 10, 20}, WinterTerrain.passCounts(true, false, 60, 10, 20, 1));
        // and the PassBudget of the old counts: 4 columns and 0.8 changes per tick, exactly as 1.29 ticked it
        PassBudget b = new PassBudget();
        int[] counts = WinterTerrain.passCounts(false, true, 96, 16, 20, 1);
        b.tick(counts[1], counts[2], Math.max(1, counts[0] / counts[2]), 8192);
        int columns = 0;
        while (b.snowColumn()) columns++;
        assertEquals(4, columns);
        assertFalse(b.mayChange(), "0.8 changes earned in the first tick");
    }

    @Test
    void theFrostKeepsItsReservedShareOfTimeAndChangesWhenTheSnowCouldUseAllOfIt() {
        long[] now = {0};
        TimeBudget time = new TimeBudget(() -> now[0]);
        Scene snow = new Scene(), frost = new Scene();
        snow.rounds.settling(true);
        frost.rounds.settling(true);
        // plenty of work for both: every column wants many changes
        for (int i = 0; i < 4; i++) {
            Arrays.fill(snow.add(new Chunk()).want, 1000);
            Arrays.fill(frost.add(new Chunk()).want, 1000);
        }
        PassBudget b = new PassBudget();
        int frostVisits = 0, snowVisits = 0;
        for (int tick = 0; tick < 50; tick++) {
            int[] counts = WinterTerrain.passCounts(true, true, 96, 16, 20, 1);
            b.tick(counts[1], counts[2], counts[0] / counts[2], 8192);
            time.start(1_000_000);
            // every visit costs 10 us: 100 visits fit into 1 ms
            int f0 = visits(frost), s0 = visits(snow);
            frost.run(ChunkRounds.timed(ChunkRounds.frost(b, true), () -> { boolean more = time.moreWithin(0, WinterTerrain.FROST_TIME_SHARE); if (more) now[0] += 10_000; return more; }));
            snow.run(ChunkRounds.timed(ChunkRounds.snow(b), () -> { boolean more = time.more(0); if (more) now[0] += 10_000; return more; }));
            frost.run(ChunkRounds.timed(ChunkRounds.frost(b, false), () -> { boolean more = time.more(0); if (more) now[0] += 10_000; return more; }));
            frostVisits += visits(frost) - f0;
            snowVisits += visits(snow) - s0;
        }
        double share = frostVisits / (double)(frostVisits + snowVisits);
        assertTrue(share >= 0.2 && share <= 0.3, "frost got " + frostVisits + " visits, snow " + snowVisits);

        // Without the time limit the change allowance decides: the frost's reserved quarter holds as in 1.24.2.
        PassBudget counts = new PassBudget();
        counts.tick(16, 1, 1000, 8192);
        int reserved = 0;
        while (counts.frostMayChange(true)) { counts.frostChanged(); reserved++; }
        assertEquals(4, reserved, "a quarter of 16 changes");
        assertTrue(counts.mayChange(), "the rest stays for the snow");
    }

    private static int visits(Scene s) {
        return s.chunks.stream().mapToInt(c -> c.visits).sum();
    }

    @Test
    void aWindyChunkEventuallyCostsZeroRaysEvenWhenEachTickRunsOutOfCones() {
        Scene scene = new Scene();
        scene.rounds.settling(true);
        Chunk chunk = scene.add(new Chunk());
        PassBudget budget = new PassBudget();
        Set<Integer> columns = new HashSet<>();
        ChunkRounds.Work<Chunk> wind = new ChunkRounds.Work<>() {
            public boolean landscape(Chunk c, int turn) {
                if (budget.mayTrace()) {
                    budget.traced(WindRay.CONE_RAYS);
                    columns.add(SnowDepth.column(0, 0, turn / 2));
                    c.shortRays = false;
                } else c.shortRays = true;
                return false;
            }
            public boolean record(Chunk c, int index) { return false; }
            public boolean incomplete() { return chunk.shortRays; }
        };
        ChunkRounds.Chunks<Chunk> chunks = new ChunkRounds.Chunks<>() {
            public boolean samples(Chunk c) { return true; }
            public boolean loaded(Chunk c) { return true; }
            public int nextActive(Chunk c, int from) { return -1; }
        };
        for (int tick = 0; tick < 64; tick++)
            scene.rounds.run(wide(budget), true, chunks, wind);
        assertTrue(scene.rounds.settled(chunk), "a partial visit must resume without erasing earlier clean visits");
        assertEquals(256, columns.size());
        assertEquals(PassBudget.RAYS_PER_TICK, budget.rays(), "the last idle tick spent no rays");
    }
}
