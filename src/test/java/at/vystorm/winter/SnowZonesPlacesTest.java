package at.vystorm.winter;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import at.vystorm.winter.season.SeasonRules;
import at.vystorm.winter.world.SnowZones;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 1.32.0: spots keep their own season settings, blizzard zones count as inside limiting spots, old files still load. */
class SnowZonesPlacesTest {
    @Test void givenSpotsLimitingAWorld_whenABlizzardZoneLiesOutside_thenTheZoneStillGetsSnow(@TempDir Path dir) throws Exception {
        UUID world = UUID.randomUUID();
        SnowZones zones = new SnowZones(dir.resolve("spots.yml"), AtomicFilesInterface.DEFAULT);
        zones.configure(true);
        zones.add("town", new SnowZones.Spot(world, 0, 0, 20));
        assertFalse(zones.allows(world, 100, 100));
        zones.extra((w, x, z) -> w.equals(world) && Math.hypot(x - 100, z - 100) <= 10);
        assertTrue(zones.allows(world, 100, 100), "inside the blizzard zone");
        assertTrue(zones.insideSpots(world, 100, 100));
        assertFalse(zones.allows(world, 150, 150), "outside both");
    }

    @Test void givenASpotWithSettings_whenSavedRemovedOrReadFromAnOldFile_thenTheSettingsFollowTheSpot(@TempDir Path dir) throws Exception {
        UUID world = UUID.randomUUID();
        Path file = dir.resolve("spots.yml");
        // a spots.yml of 1.31: no season section
        Files.writeString(file, "spots:\n  town:\n    world: " + world + "\n    x: 5\n    z: 6\n    radius: 40\n");
        SnowZones zones = new SnowZones(file, AtomicFilesInterface.DEFAULT);
        assertTrue(zones.rule("town").isEmpty());
        assertEquals("town", zones.spotAt(world, 10, 10));
        assertNull(zones.spotAt(world, 500, 10));
        assertTrue(zones.rule("town", SeasonRules.Rule.read(Map.of("season", "summer", "cold", false))));
        assertFalse(zones.rule("nowhere", SeasonRules.Rule.read(Map.of("season", "summer"))), "no such spot");
        SnowZones read = new SnowZones(file, AtomicFilesInterface.DEFAULT);
        assertEquals("summer", read.rule("town").get(SeasonRules.Key.SEASON));
        assertEquals(false, read.rule("town").get(SeasonRules.Key.COLD));
        assertEquals(new SnowZones.Spot(world, 5, 6, 40), read.spots().get("town"), "the spot itself is unchanged");
        // moving a spot (same name) keeps its settings; removing it drops them
        read.add("town", new SnowZones.Spot(world, 50, 50, 40));
        assertEquals("summer", read.rule("town").get(SeasonRules.Key.SEASON));
        assertTrue(read.remove("town"));
        read.add("town", new SnowZones.Spot(world, 50, 50, 40));
        assertTrue(read.rule("town").isEmpty());
    }

    /** The zone's Core region must not count as a protected region for Winter's own snow (found in game, 2026-12-06). */
    @Test void givenABlizzardZone_whenAnnouncedAsCoreRegion_thenItOptsInToWintersSnow() {
        UUID world = UUID.randomUUID();
        var zone = new at.vystorm.winter.world.BlizzardZones.Zone(world, 10, 20, 14, -64, 320, at.vystorm.winter.world.BlizzardZones.Strength.LIGHT);
        var region = WinterLocalSeasons.blizzardRegion("storm", zone, "WinterIsComing", "winter");
        assertEquals(at.vystorm.winter.world.BlizzardZones.REGION_KIND, region.kind());
        assertEquals(java.util.Optional.of(true), region.flag("winter"));
        assertTrue(region.shape().contains(world, 10, 64, 33));
        assertFalse(region.shape().contains(world, 10, 64, 35));
    }

    @Test void givenChosenCircles_whenProjected_thenOnlyTheirCellsTurnSnowy() {
        UUID world = UUID.randomUUID();
        var winter = new SnowZones.Spot(world, 0, 0, 12);
        var cells = SnowZones.projection(List.of(winter), world, 0, 0, 64, -64, 320);
        assertFalse(cells.isEmpty());
        for (var cell : cells) assertTrue(Math.hypot(cell.x() + 2, cell.z() + 2) <= 12);
        assertTrue(SnowZones.projection(List.of(), world, 0, 0, 64, -64, 320).isEmpty());
    }
}
