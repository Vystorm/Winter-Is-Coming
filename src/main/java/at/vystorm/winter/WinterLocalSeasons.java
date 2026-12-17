package at.vystorm.winter;

import at.vystorm.winter.season.SeasonClock;

import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/** The season per world and spot and the permanent blizzard zones (1.32.0): which local rules apply where, and the zones as Core regions. Any thread for the reads; server thread for configure and sync. */
final class WinterLocalSeasons {
    private final WinterPlugin p;

    WinterLocalSeasons(WinterPlugin p) { this.p = p; }

    /** Reads the season settings of the worlds and hands the places to the season lookup (start and reload). */
    void configureLocals() {
        if (p.locals == null) return;
        var clock = p.clock();
        Map<String, at.vystorm.winter.season.SeasonRules.Rule> worlds = new HashMap<>();
        var section = p.runtimeConfig().getConfigurationSection("seasons.worlds");
        if (section != null) for (String name : section.getKeys(false)) {
            var own = section.getConfigurationSection(name);
            if (own == null) continue;
            var rule = at.vystorm.winter.season.SeasonRules.Rule.read(own.getValues(false));
            if (!rule.isEmpty()) worlds.put(name, rule);
        }
        p.locals.configure(at.vystorm.winter.season.SeasonRules.global(clock.enabled(), clock.mode()), worlds, p.settings.calendar(), clock.anchor());
        p.locals.places(p.on(WinterSwitches.Feature.SPOTS) ? p.zones : null, p.blizzards());
        if (p.state != null) p.locals.day(p.date());
    }

    /** Changes whenever a place's season may have changed (for the terrain's done chunks). */
    public long localsRevision() { return p.locals == null ? 0 : p.locals.revision(); }

    private at.vystorm.winter.season.SeasonRules.Local fromGlobal() {
        double intensity = p.season == null ? 0 : p.season.intensity();
        var now = p.season == null || p.state == null ? new SeasonClock.Now(SeasonClock.Season.WINTER, 0.5) : p.seasonNow();
        return new at.vystorm.winter.season.SeasonRules.Local(now.season(), now.progress(), intensity, p.season == null ? "OFF" : p.season.phase(),
                p.clock().enabled(), intensity, true, 1);
    }

    private static final at.vystorm.winter.season.SeasonRules.Local THAWING =
            new at.vystorm.winter.season.SeasonRules.Local(SeasonClock.Season.WINTER, 1, 0, "THAW", false, 0, false, 0);

    /** The season of a ground column (blizzard zones at any height); a forced thaw is no winter anywhere. */
    public at.vystorm.winter.season.SeasonRules.Local localColumn(World world, double x, double z) {
        if (p.state != null && p.state.data().thaw) return THAWING;
        return p.locals == null ? fromGlobal() : p.locals.column(world.getUID(), x, z);
    }

    /** The season at a position. */
    public at.vystorm.winter.season.SeasonRules.Local localAt(Location where) {
        if (p.state != null && p.state.data().thaw) return THAWING;
        if (p.locals == null || where.getWorld() == null) return fromGlobal();
        return p.locals.at(where.getWorld().getUID(), where.getX(), where.getY(), where.getZ());
    }

    /** A place without winter (a spot or world with another season) although its world's winter is active (1.32.0). */
    public boolean noWinterAt(Player player) {
        return p.locals != null && !p.localAt(player.getLocation()).winter();
    }

    /** The blizzard zone a player stands in, if any (switch on, no forced thaw). */
    public Optional<at.vystorm.winter.world.BlizzardZones.Zone> blizzardAt(Player player) {
        var zones = p.blizzards();
        if (zones == null || p.state != null && p.state.data().thaw) return Optional.empty();
        Location at = player.getLocation();
        return zones.at(player.getWorld().getUID(), at.getX(), at.getY(), at.getZ()).map(Map.Entry::getValue);
    }

    /** Winter somewhere in the world (terrain frost and snow passes). */
    public boolean winterSomewhere(World world) {
        return world != null && (p.locals == null ? p.season.intensity() > 0 : p.locals.winterSomewhere(world.getUID()));
    }

    /** Snow or plants have work somewhere in the world. */
    public boolean workSomewhere(World world) {
        return world != null && (p.locals == null ? p.season.intensity() > 0 || p.clock().enabled() : p.locals.workSomewhere(world.getUID()));
    }

    /** The year-round plants grow somewhere in the world. */
    public boolean plantsSomewhere(World world) {
        return world != null && (p.locals == null ? p.clock().enabled() && p.season.intensity() <= 0 : p.locals.plantsSomewhere(world.getUID()));
    }

    /** Winter strength of the world itself and its spots: drives its weather and storms. */
    public double worldIntensity(World world) {
        return p.locals == null ? p.season.intensity() : p.locals.worldIntensity(world.getUID());
    }

    /** The phase of the world's own season (OFF, FROST, WINTER, THAW). */
    public String worldPhase(World world) {
        return p.locals == null ? p.season.phase() : p.locals.world(world.getUID()).phase();
    }

    /** True when only some spots or blizzard zones of the world have winter, not the world itself (weather view). */
    public boolean islandsOnly(World world) {
        return p.locals != null && p.locals.islandsOnly(world.getUID());
    }

    /**
     * A blizzard zone as a Core region: a cylinder of kind {@code winter-blizzard}. It opts in to Winter's own snow with
     * the region flag ({@code protection.region-flag}), or Winter would treat it like any protected Core region and keep
     * it snow-free.
     */
    static Vystorm.vystorm_core.region.Region blizzardRegion(String name, at.vystorm.winter.world.BlizzardZones.Zone z, String owner, String flag) {
        return Vystorm.vystorm_core.region.Region.of(at.vystorm.winter.world.BlizzardZones.REGION_KIND, name,
                        new Vystorm.vystorm_core.region.RegionShape.Cylinder(z.world(), z.x(), z.z(), z.radius(), z.minY(), z.maxY()))
                .withOwner(owner).withAttributes(Map.of("name", name)).withFlags(Map.of(flag, true));
    }

    /** Announces the blizzard zones to Core's region service (kind winter-blizzard) so other plugins and /vregion see them. */
    void syncBlizzardRegions() {
        if (p.core == null || p.blizzards == null) return;
        try {
            List<Vystorm.vystorm_core.region.Region> regions = new ArrayList<>();
            if (p.on(WinterSwitches.Feature.BLIZZARD_ZONES)) p.blizzards.zones().forEach((name, z) -> regions.add(blizzardRegion(name, z, p.getName(), p.settings.regionFlag())));
            p.core.area().regions().sync(p.owner, at.vystorm.winter.world.BlizzardZones.REGION_KIND, regions);
        } catch (RuntimeException | LinkageError unavailable) {
            p.getLogger().fine("Blizzard zones not announced to Core regions: " + unavailable);
        }
    }
}
