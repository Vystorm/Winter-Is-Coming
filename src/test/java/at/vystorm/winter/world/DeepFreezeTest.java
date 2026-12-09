package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;

import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.world.IceStages.Stage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** The Minecraft 26.4 parts of 1.34.0 that need no server: ice stages, icicle shapes, frostbite rules, door gifts. */
class DeepFreezeTest {
    @Test void withoutStagesWaterFreezesAndMeltsAsBefore() {
        assertEquals(Stage.ICE, IceStages.target(Stage.WATER, false, 3, 10, 3));
        assertEquals(Stage.ICE, IceStages.target(Stage.ICE, false, 10, 10, 3));
        assertEquals(Stage.WATER, IceStages.target(Stage.ICE, false, 11, 10, 3));
        assertEquals(Stage.WATER, IceStages.melt(Stage.ICE, false));
        // A shore that was not found (unloaded) is no reason to change anything.
        assertEquals(Stage.ICE, IceStages.target(Stage.ICE, true, -1, 10, 3));
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.BRITTLE, true, -1, 10, 3));
    }

    @Test void freshIceIsBrittleAndHardensBehindTheRim() {
        // Water always becomes brittle ice first, even right at the shore.
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.WATER, true, 1, 10, 3));
        // Later visits: near the shore it hardens, the outer rim of 3 blocks stays brittle.
        assertEquals(Stage.ICE, IceStages.target(Stage.BRITTLE, true, 7, 10, 3));
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.BRITTLE, true, 8, 10, 3));
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.BRITTLE, true, 10, 10, 3));
        // The frost grows (radius 10 -> 14): the old rim hardens, the new rim is brittle.
        assertEquals(Stage.ICE, IceStages.target(Stage.BRITTLE, true, 10, 14, 3));
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.WATER, true, 13, 14, 3));
        // No rim at all: everything hardens on the second visit.
        assertEquals(Stage.ICE, IceStages.target(Stage.BRITTLE, true, 10, 10, 0));
    }

    @Test void theThawGoesBackTheSameWay() {
        // The frost shrinks: ice inside the new rim turns brittle, ice outside the reach turns brittle, then water.
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.ICE, true, 6, 8, 3));
        assertEquals(Stage.BRITTLE, IceStages.target(Stage.ICE, true, 9, 8, 3));
        assertEquals(Stage.WATER, IceStages.target(Stage.BRITTLE, true, 9, 8, 3));
        assertEquals(Stage.BRITTLE, IceStages.melt(Stage.ICE, true));
        assertEquals(Stage.WATER, IceStages.melt(Stage.BRITTLE, true));
        // Water outside the reach stays water.
        assertEquals(Stage.WATER, IceStages.target(Stage.WATER, true, 9, 8, 3));
        // Switched off while brittle ice lies: inside the reach it hardens, outside it melts.
        assertEquals(Stage.ICE, IceStages.target(Stage.BRITTLE, false, 4, 8, 3));
        assertEquals(Stage.WATER, IceStages.target(Stage.BRITTLE, false, 9, 8, 3));
    }

    @Test void crackedBrittleIceAndReshapedIciclesStayThePlugins() {
        var entry = new TrackedBlocks.Entry(new TrackedBlocks.Key(UUID.randomUUID(), 0, 0, 0), "minecraft:water[level=0]",
                "minecraft:water[level=0]", DeepFreeze.BRITTLE_ICE_DATA, false);
        assertTrue(entry.winterBlock("minecraft:brittle_ice[age=2]"));
        assertFalse(entry.winterBlock("minecraft:ice"));
        assertFalse(entry.winterBlock("minecraft:air"));
        assertTrue(TrackedBlocks.same(Icicles.data(0, 2), "minecraft:icicle[attached=true,thickness=tip,vertical_direction=down,waterlogged=false]"));
        assertFalse(TrackedBlocks.same("minecraft:icicle", "minecraft:icicles"));
        assertFalse(TrackedBlocks.same("minecraft:snow[layers=1]", "minecraft:snow[layers=2]"));
    }

    @Test void iciclesHaveVanillaShapesAndLeaveHeadroom() {
        assertEquals(List.of("tip"), shapes(1));
        assertEquals(List.of("frustum", "tip"), shapes(2));
        assertEquals(List.of("base", "frustum", "tip"), shapes(3));
        assertEquals(List.of("base", "middle", "frustum", "tip"), shapes(4));
        assertEquals("minecraft:icicle[attached=false,thickness=tip,vertical_direction=down,waterlogged=false]", Icicles.data(0, 1));
        for (int x = -40; x < 40; x++) for (int z = -40; z < 40; z++) {
            assertEquals(0, Icicles.length(x, z, 0.4, 0.5, 2, 10), "below the minimum strength");
            int full = Icicles.length(x, z, 1.0, 0.5, 2, 10);
            assertTrue(full >= 1 && full <= 2);
            assertEquals(1, Icicles.length(x, z, 0.5, 0.5, 2, 10), "one block at the minimum strength");
            assertTrue(Icicles.length(x, z, 1.0, 0.5, 4, 3) <= 1, "two free blocks stay under the tip");
            assertEquals(0, Icicles.length(x, z, 1.0, 0.5, 4, 2), "no room, no icicle");
        }
    }

    @Test void onlySomeRoofEdgeCellsGetIcicles() {
        int chosen = 0, total = 0;
        for (int x = 0; x < 100; x++) for (int z = 0; z < 100; z++) {
            total++;
            if (Icicles.chosen(x, 70, z, 0.45)) chosen++;
            assertEquals(Icicles.chosen(x, 70, z, 0.45), Icicles.chosen(x, 70, z, 0.45), "stable");
        }
        assertTrue(chosen > total * 0.40 && chosen < total * 0.50, "share " + chosen);
        assertFalse(Icicles.chosen(1, 2, 3, 0));
        assertTrue(Icicles.chosen(1, 2, 3, 1));
    }

    @Test void frostbitesOnlyInDeepWinterAndForAStableShareOfZombies() {
        assertTrue(Frostbites.deepWinter("WINTER", 1.0, 0.9));
        assertTrue(Frostbites.deepWinter("FROST", 0.95, 0.9));
        assertFalse(Frostbites.deepWinter("FROST", 0.6, 0.9));
        assertFalse(Frostbites.deepWinter("THAW", 1.0, 0.9));
        assertFalse(Frostbites.deepWinter("OFF", 0, 0));
        int turned = 0;
        for (int i = 0; i < 4000; i++) {
            UUID id = new UUID(i * 0x9E3779B97F4A7C15L, ~i * 0xC2B2AE3D27D4EB4FL);
            if (Frostbites.turns(id, 0.5)) turned++;
            assertEquals(Frostbites.turns(id, 0.5), Frostbites.turns(id, 0.5));
        }
        assertTrue(turned > 1800 && turned < 2200, "turned " + turned);
        assertFalse(Frostbites.turns(UUID.randomUUID(), 0));
        assertTrue(Frostbites.turns(UUID.randomUUID(), 1));
    }

    @Test void settingsAreClampedAndDefaultAsShipped() throws Exception {
        var shipped = YamlConfiguration.loadConfiguration(java.nio.file.Path.of("src/main/resources/config.yml").toFile());
        assertEquals(DeepFreeze.Settings.DEFAULTS, DeepFreeze.Settings.read(shipped));
        var odd = new YamlConfiguration();
        odd.set("frost.brittle-ice.edge-blocks", -5);
        odd.set("snow.icicles.max-length", 99);
        odd.set("frostbites.chance", 7.0);
        var read = DeepFreeze.Settings.read(odd);
        assertEquals(0, read.brittleEdge());
        assertEquals(4, read.icicleMaxLength());
        assertEquals(1.0, read.frostbiteChance());
    }

    @Test void doorGiftsReplaceOnlyKnownMaterials() {
        Map<String, String> doors = new LinkedHashMap<>();
        doors.put("8", "SNOW_BRICKS 16");
        doors.put("20", "MUSIC_DISC_FLURRY 1");
        doors.put("11", "LANTERN 4");
        // A server before 26.4 knows no snow bricks and no Flurry: those doors keep their normal gift.
        Map<Integer, AdventCalendar.Reward> old = AdventCalendar.doors(doors, name -> name.equals("LANTERN") ? Material.LANTERN : null);
        assertEquals(Map.of(11, new AdventCalendar.Reward(Material.LANTERN, 4)), old);
        var settings = new AdventCalendar.Settings(true, true, true, List.of(new AdventCalendar.Reward(Material.COOKIE, 6)), old);
        assertEquals(Material.COOKIE, settings.reward(8).material());
        assertEquals(Material.LANTERN, settings.reward(11).material());
        // 26.4: every material resolves (stood in by a known one here).
        var all = AdventCalendar.doors(doors, name -> Material.SNOW_BLOCK);
        assertEquals(3, all.size());
        assertEquals(16, all.get(8).amount());
        assertThrows(IllegalArgumentException.class, () -> AdventCalendar.doors(Map.of("25", "SNOW_BRICKS 1"), n -> Material.SNOW_BLOCK));
        assertThrows(IllegalArgumentException.class, () -> AdventCalendar.doors(Map.of("x", "SNOW_BRICKS 1"), n -> Material.SNOW_BLOCK));
    }

    @Test void shippedDoorGiftsAreThe264Blocks() {
        var shipped = YamlConfiguration.loadConfiguration(java.nio.file.Path.of("src/main/resources/config.yml").toFile());
        var section = shipped.getConfigurationSection("advent-calendar.deep-freeze.doors");
        assertNotNull(section);
        Map<String, String> doors = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) doors.put(key, section.getString(key));
        assertEquals(Map.of("8", "SNOW_BRICKS 16", "11", "ICE_CRYSTAL 4", "17", "PACKED_ICE_BRICKS 16", "20", "MUSIC_DISC_FLURRY 1"), doors);
        // Read on this (26.2) API: no material resolves, so the calendar keeps the old gifts.
        assertTrue(AdventCalendar.doors(doors, DeepFreeze::material).isEmpty());
    }

    private static List<String> shapes(int length) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < length; i++) out.add(Icicles.thickness(i, length));
        return out;
    }
}
