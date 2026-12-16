package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Wave 3 wishes: northern lights and winter crops. */
class AuroraCropsTest {
    @Test void auroraOnlyAtNight() {
        assertFalse(Aurora.night(6000));
        assertFalse(Aurora.night(12000));
        assertTrue(Aurora.night(13000));
        assertTrue(Aurora.night(18000));
        assertTrue(Aurora.night(24000L * 5 + 20000));
        assertFalse(Aurora.night(23500));
    }

    @Test void auroraNightsAreStableAndMatchTheChance() {
        UUID world = UUID.fromString("2b7e1516-28ae-4d2a-abf7-158809cf4f3c");
        int nights = 0;
        for (long day = 0; day < 20000; day++) {
            boolean a = Aurora.auroraNight(world, day, 0.2);
            assertEquals(a, Aurora.auroraNight(world, day, 0.2), "same answer every time");
            if (a) nights++;
        }
        assertEquals(0.2, nights / 20000.0, 0.015);
        assertFalse(Aurora.auroraNight(world, 3, 0));
        assertTrue(Aurora.auroraNight(world, 3, 1));
    }

    @Test void curtainStaysInsideTheParticleRangeAndInTheNorth() {
        for (double t : new double[]{0, 13.7, 999}) {
            var points = Aurora.curtain(t);
            assertEquals(Aurora.COLUMNS * Aurora.ROWS, points.size());
            for (var p : points) {
                double d = Math.sqrt(p.dx() * p.dx() + p.dy() * p.dy() + p.dz() * p.dz());
                assertTrue(d <= Aurora.MAX_DISTANCE + 1e-9, "inside 32 blocks: " + d);
                assertTrue(p.dz() < 0, "northern sky");
                assertTrue(p.dy() > 8, "above the horizon");
            }
        }
    }

    @Test void cropsSlowWithWinterStrength() {
        // full winter, half growth: rolls below 0.5 grow, above wait
        assertFalse(WinterCrops.held(1, 0.5, 0.49));
        assertTrue(WinterCrops.held(1, 0.5, 0.51));
        // half winter: 75 % grow
        assertFalse(WinterCrops.held(0.5, 0.5, 0.74));
        assertTrue(WinterCrops.held(0.5, 0.5, 0.76));
        // no winter or growth-at-peak 1: never held
        assertFalse(WinterCrops.held(0, 0.5, 0.999));
        assertFalse(WinterCrops.held(1, 1, 0.999));
        // growth-at-peak 0: nothing grows at the peak
        assertTrue(WinterCrops.held(1, 0, 0.0));
        assertTrue(WinterCrops.CROPS.contains("WHEAT"));
        assertFalse(WinterCrops.CROPS.contains("OAK_SAPLING"), "trees are not crops");
    }
}
