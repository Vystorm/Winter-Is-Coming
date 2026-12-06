package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import at.vystorm.winter.world.BlizzardZones.Key;
import at.vystorm.winter.world.BlizzardZones.Strength;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Permanent blizzard zones (1.32.0): storage, lookup and what each strength setting does. */
class BlizzardZonesTest {
    static final UUID WORLD = UUID.randomUUID();

    @Test void givenTwoStrengths_whenCompared_thenEverySettingScalesItsEffect() {
        Strength light = Strength.LIGHT, extreme = Strength.EXTREME;
        assertTrue(extreme.flakesPerRun(BlizzardEffects.PERIOD_TICKS) > light.flakesPerRun(BlizzardEffects.PERIOD_TICKS), "denser snow");
        assertEquals(200, extreme.flakesPerRun(10), "400 flakes per second = 200 per half second");
        assertTrue(extreme.push() > light.push(), "stronger wind");
        assertEquals(0, new Strength(100, 0, 0, false, 0, 0).push(), "no wind, no push");
        assertTrue(extreme.eyeFlakes() > light.eyeFlakes(), "poorer sight");
        assertTrue(extreme.darkens());
        assertFalse(light.darkens());
        assertTrue(extreme.coldFactor() > light.coldFactor(), "colder in more wind");
        assertTrue(light.coldFactor() > 1, "a zone is always colder than the plain winter");
        assertTrue(extreme.damage());
        assertFalse(light.damage());
        assertTrue(extreme.buildup() > light.buildup(), "faster snow build-up");
        assertTrue(extreme.sound() > light.sound(), "louder wind");
    }

    @Test void givenValues_whenSet_thenTheyAreClampedAndCheckedLikeTheMenuSteps() {
        Strength s = Strength.STRONG.with(Key.DENSITY, "9999");
        assertEquals(400, s.density());
        assertEquals(1.0, s.with(Key.WIND, "5").wind());
        assertEquals(0.0, s.with(Key.FOG, -1.0).fog());
        assertTrue(s.with(Key.DAMAGE, "on").damage());
        assertThrows(IllegalArgumentException.class, () -> s.with(Key.DAMAGE, "maybe"));
        assertThrows(IllegalArgumentException.class, () -> s.with(Key.WIND, "NaN"));
        assertEquals(64, s.with(Key.BUILDUP, 1000).buildup());
        assertEquals(300, Key.DENSITY.step(200, 1));
        assertEquals(0, Key.DENSITY.step(400, 1), "wraps");
        assertEquals(true, Key.DAMAGE.step(false, 1));
        assertTrue(Strength.preset("EXTREME").isPresent());
        assertTrue(Strength.preset("hurricane").isEmpty());
    }

    @Test void givenZones_whenSavedAndAsked_thenTheyComeBackAndTheSmallestWins(@TempDir Path dir) throws Exception {
        BlizzardZones zones = new BlizzardZones(dir.resolve("blizzards.yml"), AtomicFilesInterface.DEFAULT);
        zones.put("valley", new BlizzardZones.Zone(WORLD, 0, 0, 50, 0, 100, Strength.LIGHT));
        zones.put("summit", new BlizzardZones.Zone(WORLD, 10, 0, 8, 0, 100, Strength.EXTREME));
        assertEquals("summit", zones.at(WORLD, 10, 50, 0).orElseThrow().getKey());
        assertEquals("valley", zones.at(WORLD, -30, 50, 0).orElseThrow().getKey());
        assertTrue(zones.at(WORLD, -30, 150, 0).isEmpty(), "above the height range");
        assertTrue(zones.at(UUID.randomUUID(), 0, 50, 0).isEmpty(), "another world");
        assertTrue(zones.coversColumn(WORLD, -30, 0));
        assertFalse(zones.coversColumn(WORLD, 80, 0));
        BlizzardZones read = new BlizzardZones(dir.resolve("blizzards.yml"), AtomicFilesInterface.DEFAULT);
        assertEquals(zones.zones(), read.zones(), "saved with position and strength");
        long revision = zones.revision();
        assertTrue(zones.remove("summit"));
        assertFalse(zones.remove("summit"));
        assertNotEquals(revision, zones.revision());
    }

    @Test void givenAnAdminNearTheEdge_whenEdgeShown_thenOnlyPointsNearHimAndNothingFarAway() {
        var zone = new BlizzardZones.Zone(WORLD, 0, 0, 40, 0, 100, Strength.STRONG);
        var near = BlizzardEffects.edgePoints(zone, 45, 0, 20, 96);
        assertFalse(near.isEmpty());
        for (double[] p : near) {
            assertEquals(40, Math.hypot(p[0] - 0.5, p[1] - 0.5), 1e-6, "on the circle");
            assertTrue(Math.hypot(p[0] - 45, p[1]) <= 20);
        }
        assertTrue(BlizzardEffects.edgePoints(zone, 200, 0, 40, 96).isEmpty(), "too far from the edge");
        assertTrue(BlizzardEffects.edgePoints(zone, 0, 0, 200, 10).size() <= 10, "capped");
    }

    @Test void givenTheWindDirection_whenPushing_thenTheWindBlowsAwayFromWhereItComesFrom() {
        var fromWest = BlizzardEffects.windTo(270);
        assertEquals(1, fromWest.getX(), 1e-9, "a west wind blows east (+x)");
        assertEquals(0, fromWest.getZ(), 1e-9);
        var fromNorth = BlizzardEffects.windTo(0);
        assertEquals(1, fromNorth.getZ(), 1e-9, "a north wind blows south (+z)");
    }
}
