package at.vystorm.winter.world;

/**
 * The stages of the plugin's pond ice (1.34.0, Minecraft 26.4): still water freezes to brittle ice first and hardens to
 * ice once the frozen area has grown past it, so a pond keeps a thin brittle rim at its outer edge; the thaw goes back
 * the same way, ice to brittle ice to water. Without brittle ice (older server, or {@code frost.brittle-ice.enabled}
 * false) water freezes straight to ice and melts straight back, exactly as up to 1.33.
 */
public final class IceStages {
    private IceStages() {}

    public enum Stage { WATER, BRITTLE, ICE }

    /** One step of melting: ice becomes brittle ice first (with stages), brittle ice becomes water. */
    public static Stage melt(Stage now, boolean stages) {
        return now == Stage.ICE && stages ? Stage.BRITTLE : Stage.WATER;
    }

    /**
     * Where a cell of the plugin's ice (or still water) is going.
     *
     * @param distance water steps to the nearest shore, {@code -1} when no shore was found (unknown: keep as it is)
     * @param radius   how far from the shore the frost reaches now
     * @param edge     blocks of brittle ice at the outer edge of the frozen area
     */
    public static Stage target(Stage now, boolean stages, int distance, int radius, int edge) {
        if (distance < 0) return now;
        if (distance > radius) return now == Stage.WATER ? Stage.WATER : melt(now, stages);
        if (!stages) return Stage.ICE;
        // Fresh ice is always brittle first; it hardens on a later visit.
        if (now == Stage.WATER) return Stage.BRITTLE;
        return distance <= radius - edge ? Stage.ICE : Stage.BRITTLE;
    }
}
