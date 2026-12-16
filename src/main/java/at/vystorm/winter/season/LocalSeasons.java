package at.vystorm.winter.season;

import at.vystorm.winter.season.SeasonRules.Local;
import at.vystorm.winter.season.SeasonRules.Rule;
import at.vystorm.winter.world.BlizzardZones;
import at.vystorm.winter.world.SnowZones;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/**
 * The season at a place (1.32.0): a permanent blizzard zone is always full winter; otherwise the smallest season spot
 * around the place with its own settings, then the world's settings ({@code seasons.worlds.<name>}), then the global
 * ones. Results per spot and world are kept until the day, a setting, a spot or a zone changes. Server thread; tested
 * without a server.
 */
public final class LocalSeasons {
    /** Where a place's season comes from, for {@code /winter season} and the menus. */
    public enum Source { GLOBAL, WORLD, SPOT, BLIZZARD }
    public record Here(Local local, Source source, String name) {}

    private final Function<UUID, String> worldNames;
    private Rule global = SeasonRules.global(false, SeasonClock.Mode.REAL);
    private Map<String, Rule> worldRules = Map.of();
    private SnowZones spots;
    private BlizzardZones blizzards;
    private SeasonCalendar calendar;
    private LocalDate anchor = SeasonClock.DEFAULT_ANCHOR, date;
    private final Map<UUID, Local> worlds = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Local> spotLocals = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> names = new java.util.concurrent.ConcurrentHashMap<>();
    private long settingsRevision, seen = Long.MIN_VALUE;

    /** @param worldNames world id to name (Bukkit), asked once per world */
    public LocalSeasons(Function<UUID, String> worldNames) { this.worldNames = worldNames; }

    /** New settings (start and reload): the global rule and the rules per world name. */
    public void configure(Rule global, Map<String, Rule> worldRules, SeasonCalendar calendar, LocalDate anchor) {
        this.global = Objects.requireNonNull(global);
        this.worldRules = Map.copyOf(worldRules);
        this.calendar = Objects.requireNonNull(calendar);
        this.anchor = anchor;
        settingsRevision++;
        clear();
    }

    public void places(SnowZones spots, BlizzardZones blizzards) {
        this.spots = spots;
        this.blizzards = blizzards;
        settingsRevision++;
        clear();
    }

    public Rule global() { return global; }
    public Map<String, Rule> worldRules() { return worldRules; }
    public Rule worldRule(String name) { return worldRules.getOrDefault(name, Rule.EMPTY); }

    /** The day all places are computed for; a new day drops the kept results. */
    public void day(LocalDate day) {
        if (!day.equals(date)) { date = day; clear(); }
    }

    /** Changes whenever any place's season may have changed: the day, a setting, a spot or a zone. */
    public long revision() {
        long r = settingsRevision * 31 + Objects.hashCode(date);
        if (spots != null) r = r * 31 + spots.revision();
        if (blizzards != null) r = r * 31 + blizzards.revision();
        return r;
    }

    private void fresh() {
        long r = revision();
        if (r != seen) { seen = r; worlds.clear(); spotLocals.clear(); }
    }
    private void clear() { worlds.clear(); spotLocals.clear(); seen = Long.MIN_VALUE; }

    private String name(UUID world) { return names.computeIfAbsent(world, id -> String.valueOf(worldNames.apply(id))); }

    /** The world's own season, without spots and zones. */
    public Local world(UUID world) {
        fresh();
        return worlds.computeIfAbsent(world, id -> compute(SeasonRules.resolve(worldRule(name(id)), global)));
    }

    /** A spot's season: its own settings over its world's. */
    public Local spot(String name) {
        fresh();
        if (spots == null || !spots.spots().containsKey(name)) return null;
        return spotLocals.computeIfAbsent(name, n -> {
            UUID world = spots.spots().get(n).world();
            return compute(SeasonRules.resolve(spots.rule(n), worldRule(name(world)), global));
        });
    }

    private Local compute(SeasonRules.Resolved resolved) {
        if (calendar == null || date == null) return Local.NONE;
        return SeasonRules.compute(resolved, date, calendar, anchor);
    }

    /** The season at a block (the y decides for the height range of blizzard zones). */
    public Local at(UUID world, double x, double y, double z) { return here(world, x, y, z).local(); }

    /** The season of a ground column: a blizzard zone counts at any height. */
    public Local column(UUID world, double x, double z) { return here(world, x, Double.NaN, z).local(); }

    /** The season at a place and where it comes from; {@code y} NaN = the whole column. */
    public Here here(UUID world, double x, double y, double z) {
        if (blizzards != null && !blizzards.zones().isEmpty()) {
            if (Double.isNaN(y) ? blizzards.coversColumn(world, x, z) : blizzards.at(world, x, y, z).isPresent()) {
                String zone = Double.isNaN(y) ? null : blizzards.at(world, x, y, z).map(Map.Entry::getKey).orElse(null);
                return new Here(Local.BLIZZARD, Source.BLIZZARD, zone);
            }
        }
        if (spots != null && !spots.spots().isEmpty()) {
            String spot = spots.spotAt(world, x, z);
            if (spot != null && !spots.rule(spot).isEmpty()) return new Here(spot(spot), Source.SPOT, spot);
        }
        String worldName = name(world);
        return new Here(world(world), worldRules.containsKey(worldName) ? Source.WORLD : Source.GLOBAL, worldName);
    }

    /** Strongest winter of the world itself and of its spots (zones not counted): drives the world's weather and storms. */
    public double worldIntensity(UUID world) {
        double best = world(world).intensity();
        if (spots != null) for (var e : spots.spots().entrySet())
            if (e.getValue().world().equals(world) && !spots.rule(e.getKey()).isEmpty()) best = Math.max(best, spot(e.getKey()).intensity());
        return best;
    }

    /** True when it is winter anywhere in the world: the world, one of its spots or a blizzard zone. */
    public boolean winterSomewhere(UUID world) {
        return worldIntensity(world) > 0 || blizzards != null && blizzards.inWorld(world);
    }

    /** True when the snow or the plants have work anywhere in the world (the terrain passes skip the others). */
    public boolean workSomewhere(UUID world) {
        return winterSomewhere(world) || plantsSomewhere(world);
    }

    /** True when the year-round plants grow somewhere in the world right now (a place with plants on and no winter). */
    public boolean plantsSomewhere(UUID world) {
        Local own = world(world);
        if (own.plants() && own.intensity() <= 0) return true;
        if (spots != null) for (var e : spots.spots().entrySet()) {
            if (!e.getValue().world().equals(world) || spots.rule(e.getKey()).isEmpty()) continue;
            Local local = spot(e.getKey());
            if (local.plants() && local.intensity() <= 0) return true;
        }
        return false;
    }

    /**
     * True when the world's whole-world winter view (weather and snowy biome for everyone) does not fit: the world itself
     * has no winter, but some spots or zones in it do. Then only those places get the snow view.
     */
    public boolean islandsOnly(UUID world) {
        return world(world).intensity() <= 0 && winterSomewhere(world);
    }

    /** Spots and zones of the world where it is winter, as circles for the snowy-biome view. */
    public List<SnowZones.Spot> winterCircles(UUID world) {
        List<SnowZones.Spot> out = new ArrayList<>();
        if (spots != null) for (var e : spots.spots().entrySet()) {
            SnowZones.Spot s = e.getValue();
            if (!s.world().equals(world)) continue;
            Local local = spots.rule(e.getKey()).isEmpty() ? world(world) : spot(e.getKey());
            if (local.intensity() > 0) out.add(s);
        }
        if (blizzards != null) for (BlizzardZones.Zone z : blizzards.zones().values())
            if (z.world().equals(world)) out.add(new SnowZones.Spot(z.world(), z.x(), z.z(), z.radius()));
        return out;
    }
}
