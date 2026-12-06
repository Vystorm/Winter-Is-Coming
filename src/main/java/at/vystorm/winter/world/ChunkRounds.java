package at.vystorm.winter.world;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

/**
 * The snow pass's walk over the loaded chunks (1.27.0): one column per visit, chunk after chunk, alternating a record
 * visit (reconcile one tracked position) with a landscape column (lay snow, grow plants).
 * <p>
 * Two rules keep the work where something can change:
 * <ul>
 *   <li>record visits walk a cursor over the positions that still have to come back; given-up markers (a bulk edit or
 *       a player took the cell) cost no visit;</li>
 *   <li>a chunk with nothing to restore and nothing to sample costs no column ({@link PassBudget#idleSkip}); while the
 *       landscape half has nothing to do (a thaw), every visit of a chunk is a record visit.</li>
 * </ul>
 * Before, a record visit took index {@code (visits / 2) % records}. Each visit that removed the last layer of a cell
 * shrank the record count by one and so moved that index by about visits / records positions: on a server that had run
 * for a while the walk jumped over a block of remaining snow and found about one cell per lap, and a restart (counter
 * back to 0) cleared it at once. On top, every loaded chunk took the same share of the columns, also chunks without
 * records, and record visits went to given-up markers (measured in the stall: 96 % of the columns went to 203 chunks
 * without records, 99 % of the record visits to markers). Pure (no Bukkit), so the scheduling is unit-tested on its own.
 * <p>
 * The coastal frost walks with a second instance on its own budget ({@link #run(Budget, boolean, Chunks, Work)}): the
 * old frost cursor had the same {@code (visits / 2) % records} index, so ice whose shore went out of reach while the
 * winter fades melted at about one cell per lap. A frost visit whose shore search does not fit this tick is
 * {@link Work#deferred deferred}: the walk stays on that chunk, record and column for the next tick, as before.
 * <p>
 * Done-marks (1.30.0, {@link #settling}): a chunk is <em>settled</em> for this walk once a full round over its columns
 * and records changed nothing (one visit adds or takes at most one layer, so a clean round means nothing there can
 * change for the current inputs). A settled chunk leaves the round and costs nothing until it is {@link #wake woken}:
 * by a change in or next to it, by its chunk loading again, or by {@link #wakeAll} when the inputs change (frost value,
 * date, settings, switches). A chunk with nothing to restore and nothing to sample settles at its first visit. A visit
 * whose chunk still has a change waiting to be applied ({@link Chunks#pending}) or that a budget cut short
 * ({@link Work#incomplete}) never counts as clean.
 */
final class ChunkRounds<K> {
    /** The column and change allowance of one walk. */
    interface Budget {
        /** Another visit fits: a change is allowed and a column is taken. */
        boolean visit();
        /** The visited chunk had nothing to do: its column is given back (capped). */
        void idle();
        void changed();
        /** A deferred visit gives its column back. */
        void back();
    }
    /** The snow pass's share of the {@link PassBudget}. */
    static Budget snow(PassBudget b) {
        return new Budget() {
            @Override public boolean visit() { return b.mayChange() && b.snowColumn(); }
            @Override public void idle() { b.idleSkip(); }
            @Override public void changed() { b.changed(); }
            @Override public void back() { }
        };
    }
    /** The coastal frost's share: its own columns, the reserved part of the changes first ({@code reservedOnly}). */
    static Budget frost(PassBudget b, boolean reservedOnly) {
        return new Budget() {
            @Override public boolean visit() { return b.frostMayChange(reservedOnly) && b.frostColumn(); }
            @Override public void idle() { b.frostIdleSkip(); }
            @Override public void changed() { b.frostChanged(); }
            @Override public void back() { b.frostColumnBack(); }
        };
    }
    /** What the walk needs to know about a chunk. */
    interface Chunks<K> {
        boolean loaded(K chunk);
        /** Index of the first position at or after {@code from} still to restore, -1 when none. */
        int nextActive(K chunk, int from);
        /** The landscape half has something to do in this chunk now (snow to lay or plants to grow). */
        boolean samples(K chunk);
        /** Records of the chunk, given-up markers included (the length of a clean round, 1.30.0). */
        default int records(K chunk) { return 0; }
        /** A change planned in this chunk is not in the world yet: a visit there is never clean (1.30.0). */
        default boolean pending(K chunk) { return false; }
    }
    /** The work of one visit; each returns true when it planned a change. */
    interface Work<K> {
        boolean record(K chunk, int index);
        /** @param turn the chunk's visit counter, as the landscape columns have always been chosen from it */
        boolean landscape(K chunk, int turn);
        /** Asked after each visit: true = the visit could not be done this tick and is repeated first next tick. */
        default boolean deferred() { return false; }
        /**
         * Asked after each visit (1.30.0): true = a budget cut the visit short (wind rays), so "nothing changed" is no
         * proof that nothing would change. In settling mode resume this visit next tick.
         */
        default boolean incomplete() { return false; }
    }
    /**
     * A walk's budget that also asks the tick's time first (1.30.0, {@code performance.max-millis-per-tick}): a visit
     * starts only while {@code time} says another unit fits, then takes its column as before.
     */
    static Budget timed(Budget inner, BooleanSupplier time) {
        return new Budget() {
            @Override public boolean visit() { return time.getAsBoolean() && inner.visit(); }
            @Override public void idle() { inner.idle(); }
            @Override public void changed() { inner.changed(); }
            @Override public void back() { inner.back(); }
        };
    }

    /** Clean visits in a row that settle a chunk: every column (two visits each, records and columns alternate) and record. */
    static int need(int records) {
        return 2 * Math.max(256, records);
    }

    private final ArrayDeque<K> order = new ArrayDeque<>();
    private final Set<K> queued = new HashSet<>();
    private final Map<K, Integer> turns = new HashMap<>();
    private final Map<K, Integer> cursors = new HashMap<>();

    // ---- done-marks (1.30.0) ----
    private boolean settling;
    /** Settled chunks: still in {@link #queued}, not in {@link #order}. */
    private final Set<K> settled = new HashSet<>();
    /** Clean visits in a row and the record count they were made with. */
    private final Map<K, int[]> clean = new HashMap<>();
    private long settledTotal;
    /** Chunks taken from the round since the last {@link #nearestFirst} sort; a sort waits for a full lap. */
    private int popped;

    /** Adds a chunk at the end of the round (once); a settled chunk gets work again (its chunk loaded anew). */
    void add(K chunk) {
        if (queued.add(chunk)) order.addLast(chunk);
        else wake(chunk);
    }
    /** Chunks in the round, settled ones not counted. */
    int size() {
        return order.size();
    }
    /** Switches the done-marks on or off; off wakes every settled chunk, so the walk is the one of 1.29. */
    void settling(boolean on) {
        if (settling && !on) wakeAll();
        settling = on;
    }
    boolean settling() {
        return settling;
    }
    /** Loaded chunks this walk knows: in the round or settled. */
    int known() {
        return queued.size();
    }
    int settledCount() {
        return settled.size();
    }
    boolean settled(K chunk) {
        return settled.contains(chunk);
    }
    Set<K> settledKeys() {
        return java.util.Collections.unmodifiableSet(settled);
    }
    /** How often a chunk settled since start. */
    long settledTotal() {
        return settledTotal;
    }
    /** Something in or next to the chunk changed: its clean round starts again and a settled chunk rejoins the round. */
    void wake(K chunk) {
        clean.remove(chunk);
        if (settled.remove(chunk)) order.addLast(chunk);
    }
    /** The inputs changed (frost value, date, settings, switches): every chunk has work again. */
    void wakeAll() {
        clean.clear();
        if (settled.isEmpty()) return;
        order.addAll(settled);
        settled.clear();
    }
    /** The chunk left the memory: a settled chunk is forgotten here (one in the round leaves at its next visit). */
    void remove(K chunk) {
        clean.remove(chunk);
        if (settled.remove(chunk)) {
            queued.remove(chunk);
            turns.remove(chunk);
            cursors.remove(chunk);
        }
    }
    /**
     * Nearest to players first (1.30.0): sorts the round by {@code distance} (stable), but only after a full lap since the
     * last sort, so far chunks are never starved: every chunk in the round still gets its visit each lap.
     */
    void nearestFirst(ToIntFunction<K> distance) {
        if (popped < order.size()) return;
        popped = 0;
        java.util.List<K> list = new java.util.ArrayList<>(order);
        Map<K, Integer> d = new HashMap<>();
        for (K k : list) d.put(k, distance.applyAsInt(k));
        list.sort(java.util.Comparator.comparingInt(d::get));
        order.clear();
        order.addAll(list);
    }
    private void settle(K ref) {
        clean.remove(ref);
        settled.add(ref);
        settledTotal++;
    }

    /**
     * Visits chunks while the budget has columns and changes.
     * @param touches false = the plugin's snow stays as it is (snow.enabled off): no record visits
     */
    void run(PassBudget budget, boolean touches, Chunks<K> chunks, Work<K> work) {
        run(snow(budget), touches, chunks, work);
    }
    /** The same walk on any budget (the frost's). */
    void run(Budget budget, boolean touches, Chunks<K> chunks, Work<K> work) {
        while (!order.isEmpty() && budget.visit()) {
            K ref = order.removeFirst();
            popped++;
            if (!chunks.loaded(ref)) {
                queued.remove(ref);
                turns.remove(ref);
                cursors.remove(ref);
                clean.remove(ref);
                continue;
            }
            order.addLast(ref);
            boolean samples = chunks.samples(ref);
            int at = touches ? chunks.nextActive(ref, cursors.getOrDefault(ref, 0)) : -1;
            if (at < 0 && !samples) {
                budget.idle();
                // Nothing to restore and nothing to sample: nothing changes here until a change or new inputs wake it.
                if (settling && !chunks.pending(ref)) {
                    order.removeLastOccurrence(ref);
                    settle(ref);
                }
                continue;
            }
            int turn = turns.merge(ref, 1, Integer::sum) - 1;
            Integer cursor = cursors.get(ref);
            boolean changed;
            if (at >= 0 && (!samples || turn % 2 == 0)) {
                cursors.put(ref, at + 1);
                changed = work.record(ref, at);
            } else changed = samples && work.landscape(ref, turn);
            if (work.deferred() || settling && work.incomplete()) {
                // Back to this very chunk, record and column next tick.
                turns.put(ref, turn);
                if (cursor == null) cursors.remove(ref);
                else cursors.put(ref, cursor);
                order.removeLastOccurrence(ref);
                order.addFirst(ref);
                budget.back();
                return;
            }
            if (changed) budget.changed();
            if (settling) count(ref, changed || chunks.pending(ref), chunks.records(ref));
        }
    }
    /** One visit's result for the done-mark; a changed record count starts the clean round again (the walk shifts). */
    private void count(K ref, boolean dirty, int records) {
        int[] c = clean.get(ref);
        if (dirty || c == null || c[1] != records) {
            clean.put(ref, new int[]{dirty ? 0 : 1, records});
            return;
        }
        if (++c[0] >= need(records)) {
            order.removeLastOccurrence(ref);
            settle(ref);
        }
    }
}
