package at.vystorm.winter.world;

import java.util.function.LongSupplier;

/**
 * The terrain pass's time per tick (1.30.0, {@code performance.max-millis-per-tick}). The pass asks {@link #more} before
 * every unit of work (one column or record visit, including its shore search and its edit), so a tick never runs
 * longer than the limit plus one unit. Work that a visit queues but that runs later (the record write at the end of
 * the tick, the block change at the start of the next) is reserved up front with its measured cost per change.
 */
public final class TimeBudget {
    private final LongSupplier clock;
    private long start, limit;
    /** Measured cost per queued change of the record write and of applying it, nanoseconds (moving averages). */
    private double writeCost = 20_000, applyCost = 20_000;

    public TimeBudget(LongSupplier clock) {
        this.clock = clock;
    }
    /** Starts a tick; {@code limitNanos <= 0} switches the time limit off (count limits only, as up to 1.29). */
    public void start(long limitNanos) {
        start = clock.getAsLong();
        limit = limitNanos;
    }
    public boolean on() {
        return limit > 0;
    }
    public long limit() {
        return limit;
    }
    public long elapsed() {
        return clock.getAsLong() - start;
    }
    public long now() {
        return clock.getAsLong();
    }
    /** True while one more unit fits: time used plus the reserve for {@code queued} changes stays below the limit. */
    public boolean more(int queued) {
        return limit <= 0 || elapsed() + reserve(queued) < limit;
    }
    /** {@link #more} against a share of the limit (the frost's reserved turn). */
    public boolean moreWithin(int queued, double share) {
        return limit <= 0 || elapsed() + reserve(queued) < limit * share;
    }
    public double applyCost() {
        return applyCost;
    }
    public double writeCost() {
        return writeCost;
    }
    public long reserve(int queued) {
        return (long)(queued * (writeCost + applyCost));
    }
    public void measuredWrite(long nanos, int changes) {
        if (changes > 0) writeCost = blend(writeCost, nanos / (double)changes);
    }
    public void measuredApply(long nanos, int changes) {
        if (changes > 0) applyCost = blend(applyCost, nanos / (double)changes);
    }
    private static double blend(double old, double sample) {
        return old * 0.8 + Math.min(sample, 5_000_000) * 0.2;
    }
}
