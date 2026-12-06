package at.vystorm.winter.season;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import at.vystorm.winter.season.SeasonClock.Mode;
import at.vystorm.winter.season.SeasonClock.Season;
import at.vystorm.winter.season.SeasonRules.Key;
import at.vystorm.winter.season.SeasonRules.Rule;
import at.vystorm.winter.world.BlizzardZones;
import at.vystorm.winter.world.SnowZones;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The season of a place: blizzard zone, then spot, then world, then the global settings (1.32.0). */
class LocalSeasonsTest {
    static final UUID OVERWORLD = UUID.randomUUID(), ISLAND = UUID.randomUUID();
    static final LocalDate PEAK = LocalDate.of(2026, 12, 24), JULY = LocalDate.of(2026, 7, 1);

    LocalSeasons locals(SnowZones spots, BlizzardZones zones, Map<String, Rule> worlds) {
        var locals = new LocalSeasons(id -> id.equals(OVERWORLD) ? "world" : "island");
        locals.configure(SeasonRules.global(false, Mode.REAL), worlds, SeasonRulesTest.CAL, SeasonClock.DEFAULT_ANCHOR);
        locals.places(spots, zones);
        return locals;
    }

    @Test void givenNoSettings_whenAsked_thenEveryPlaceHasTheGlobalSeason(@TempDir Path dir) throws Exception {
        SnowZones spots = new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT);
        spots.configure(true);
        spots.add("town", new SnowZones.Spot(OVERWORLD, 0, 0, 50));
        var locals = locals(spots, null, Map.of());
        locals.day(PEAK);
        assertEquals(1, locals.column(OVERWORLD, 0, 0).intensity(), 1e-9);
        assertEquals(1, locals.column(OVERWORLD, 500, 500).intensity(), 1e-9);
        assertEquals(LocalSeasons.Source.GLOBAL, locals.here(OVERWORLD, 0, 64, 0).source(), "a spot without own settings follows its world");
        locals.day(JULY);
        assertEquals(0, locals.column(OVERWORLD, 0, 0).intensity());
        assertFalse(locals.winterSomewhere(OVERWORLD));
    }

    @Test void givenWorldAndSpotSettings_whenAsked_thenTheSpotWinsInsideAndTheWorldOutside(@TempDir Path dir) throws Exception {
        SnowZones spots = new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT);
        spots.configure(false);   // spots do not limit the snow: they are islands with their own season
        spots.add("beach", new SnowZones.Spot(OVERWORLD, 100, 100, 30));
        spots.add("harbour", new SnowZones.Spot(OVERWORLD, 100, 100, 10));
        spots.rule("beach", Rule.read(Map.of("season", "summer")));
        spots.rule("harbour", Rule.read(Map.of("season", "spring", "plants", true)));
        var locals = locals(spots, null, Map.of("world", Rule.read(Map.of("season", "winter")), "island", Rule.read(Map.of("snow-strength", 0.5))));
        locals.day(JULY);
        var outside = locals.here(OVERWORLD, 0, 64, 0);
        assertEquals(LocalSeasons.Source.WORLD, outside.source());
        assertEquals(1, outside.local().intensity(), 1e-9, "the world is always winter");
        var beach = locals.here(OVERWORLD, 120, 64, 100);
        assertEquals(LocalSeasons.Source.SPOT, beach.source());
        assertEquals("beach", beach.name());
        assertEquals(Season.SUMMER, beach.local().season());
        assertEquals(0, beach.local().intensity());
        var harbour = locals.here(OVERWORLD, 100, 64, 100);
        assertEquals("harbour", harbour.name(), "nested spots: the smallest wins");
        assertEquals(Season.SPRING, harbour.local().season());
        assertTrue(harbour.local().plants());
        assertTrue(locals.plantsSomewhere(OVERWORLD));
        // the other world: its own snow strength, the global calendar (no winter in July)
        assertEquals(0, locals.column(ISLAND, 0, 0).snowIntensity());
        locals.day(PEAK);
        assertEquals(0.5, locals.column(ISLAND, 0, 0).snowIntensity(), 1e-9);
        assertEquals(1, locals.column(ISLAND, 0, 0).intensity(), 1e-9);
    }

    @Test void givenAWinterSpotInASummerWorld_whenAsked_thenOnlyTheSpotHasWinter(@TempDir Path dir) throws Exception {
        SnowZones spots = new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT);
        spots.configure(false);
        spots.add("rink", new SnowZones.Spot(OVERWORLD, 0, 0, 20));
        spots.rule("rink", Rule.EMPTY.with(Key.SEASON, "winter"));
        var locals = locals(spots, null, Map.of("world", Rule.read(Map.of("season", "summer"))));
        locals.day(PEAK);
        assertEquals(1, locals.column(OVERWORLD, 5, 5).intensity(), 1e-9);
        assertEquals(0, locals.column(OVERWORLD, 50, 50).intensity());
        assertTrue(locals.winterSomewhere(OVERWORLD));
        assertTrue(locals.islandsOnly(OVERWORLD), "the world itself has no winter: only the rink gets the snow view");
        assertEquals(1, locals.winterCircles(OVERWORLD).size());
        assertEquals(1, locals.worldIntensity(OVERWORLD), 1e-9);
        // saved and read back
        assertEquals("winter", new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT).rule("rink").get(Key.SEASON));
    }

    @Test void givenABlizzardZone_whenAsked_thenItIsFullWinterWhateverTheSeason(@TempDir Path dir) throws Exception {
        BlizzardZones zones = new BlizzardZones(dir.resolve("blizzards.yml"), AtomicFilesInterface.DEFAULT);
        zones.put("peak", new BlizzardZones.Zone(OVERWORLD, 0, 0, 16, 60, 120, BlizzardZones.Strength.STRONG));
        var locals = locals(null, zones, Map.of());
        locals.day(JULY);
        assertEquals(LocalSeasons.Source.BLIZZARD, locals.here(OVERWORLD, 3, 70, 3).source());
        assertEquals(1, locals.at(OVERWORLD, 3, 70, 3).intensity());
        assertEquals(1, locals.column(OVERWORLD, 3, 3).snowIntensity(), "the snow lies in the zone at any height");
        assertEquals(0, locals.at(OVERWORLD, 3, 200, 3).intensity(), "above the zone's height range");
        assertEquals(0, locals.column(OVERWORLD, 40, 0).intensity(), "outside the circle");
        assertTrue(locals.winterSomewhere(OVERWORLD));
        assertFalse(locals.winterSomewhere(ISLAND));
        assertTrue(locals.islandsOnly(OVERWORLD));
    }

    @Test void givenAChange_whenTheRevisionIsRead_thenItMoves(@TempDir Path dir) throws Exception {
        SnowZones spots = new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT);
        BlizzardZones zones = new BlizzardZones(dir.resolve("blizzards.yml"), AtomicFilesInterface.DEFAULT);
        var locals = locals(spots, zones, Map.of());
        locals.day(PEAK);
        long start = locals.revision();
        spots.add("a", new SnowZones.Spot(OVERWORLD, 0, 0, 10));
        long afterSpot = locals.revision();
        assertNotEquals(start, afterSpot);
        zones.put("z", new BlizzardZones.Zone(OVERWORLD, 0, 0, 10, 0, 100, BlizzardZones.Strength.LIGHT));
        assertNotEquals(afterSpot, locals.revision());
        long before = locals.revision();
        locals.day(PEAK.plusDays(1));
        assertNotEquals(before, locals.revision(), "a new day");
    }
}
