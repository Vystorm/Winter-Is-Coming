package at.vystorm.winter.world;

import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import at.vystorm.winter.WinterFlags;
import at.vystorm.winter.WinterPlugin;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class WinterStormsTest {
    private static final WinterStorms.Options OPTIONS = new WinterStorms.Options(true, 60, 120, 2, 6, 0.5, 1.6, 2.5, true);

    @Test
    void givenFullWinter_whenPlanned_thenGapWarningAndDurationFit() {
        for (int seed = 0; seed < 50; seed++) {
            WinterStorms.Storm storm = WinterStorms.plan(0, OPTIONS, 1, new Random(seed));
            assertNotNull(storm);
            assertTrue(storm.start() >= 60 * 60_000L && storm.start() <= 120 * 60_000L);
            assertEquals(storm.start() - 2 * 60_000L, storm.warnAt());
            assertEquals(storm.start() + 6 * 60_000L, storm.end());
        }
    }

    @Test
    void givenWeakOrNoWinter_whenPlanned_thenRarerOrNone() {
        assertNull(WinterStorms.plan(0, OPTIONS, 0, new Random(1)));
        WinterStorms.Storm weak = WinterStorms.plan(0, OPTIONS, 0.25, new Random(1));
        assertTrue(weak.start() >= 4 * 60 * 60_000L, "a quarter-strength winter stretches the gap four times");
        assertNull(WinterStorms.plan(0, new WinterStorms.Options(false, 60, 120, 2, 6, 0.5, 1.6, 2.5, true), 1, new Random(1)));
    }

    @Test void stormVisualOptOutKeepsOneExposureWarningAndFiltersDistantPlayers() {
        var plugin = mock(WinterPlugin.class);
        var world = mock(World.class);
        when(world.getUID()).thenReturn(java.util.UUID.randomUUID());
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(plugin.controls(world)).thenReturn(true);
        when(plugin.runtimeConfig()).thenReturn(new YamlConfiguration());
        when(plugin.flags()).thenReturn(WinterFlags.NONE);
        when(plugin.settings()).thenReturn(mock(at.vystorm.winter.WinterSettings.class));
        when(plugin.season()).thenReturn(new at.vystorm.winter.season.SeasonCalendar.State(1,"WINTER",2026,"NONE",0));
        when(plugin.lang()).thenReturn(mock(Vystorm.vystorm_core.lang.Lang.class));
        var player = mock(Player.class);
        var distant = mock(Player.class);
        when(distant.getUniqueId()).thenReturn(java.util.UUID.randomUUID());   // real players always have an id (concurrent sets, Folia)
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(world,0,64,0));
        when(player.getGameMode()).thenReturn(org.bukkit.GameMode.SURVIVAL);
        var block = mock(org.bukkit.block.Block.class);
        when(world.getBlockAt(any(Location.class))).thenReturn(block);
        when(world.getPlayers()).thenReturn(java.util.List.of(player,distant));
        when(plugin.winterAt(player)).thenReturn(true);
        var snowfall = mock(Snowfall.class);
        when(plugin.snowfall()).thenReturn(snowfall);
        when(snowfall.optedOut(player)).thenReturn(true);
        var storms = new WinterStorms(plugin);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class); var biomes = mockStatic(BiomeKeys.class);
             var cold = mockStatic(WinterCold.class)) {
            bukkit.when(org.bukkit.Bukkit::getWorlds).thenReturn(java.util.List.of(world));
            biomes.when(() -> BiomeKeys.key(any())).thenReturn("plains");
            var settings = plugin.cold();
            cold.when(() -> WinterCold.exposure(player,settings)).thenReturn(ColdModel.Exposure.OUTSIDE);
            storms.start(world, WinterStorms.Kind.BLIZZARD);
            storms.tick(); storms.tick();
            verify(plugin.lang(),times(1)).actionBar(eq(player),eq("storm.shelter"),any(Object[].class));
            verify(player,never()).addPotionEffect(any());
            verify(distant,never()).getLocation();
        }
    }

    @Test void deniedBlizzardLeavesTheLocalColdRateAlone() {
        WinterPlugin plugin = mock(WinterPlugin.class);
        when(plugin.runtimeConfig()).thenReturn(new YamlConfiguration());
        var flags = mock(WinterFlags.class);
        when(plugin.flags()).thenReturn(flags);
        World world = mock(World.class);
        when(world.getUID()).thenReturn(java.util.UUID.randomUUID());   // real worlds always have an id (concurrent maps, Folia)
        Player player = mock(Player.class);
        Location at = new Location(world, 2, 64, 4);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(at);
        var storms = new WinterStorms(plugin);
        storms.start(world, WinterStorms.Kind.BLIZZARD);
        assertEquals(1, storms.coldFactor(player));
        when(flags.allowed(WinterFlags.Key.STORMS, null, at, false)).thenReturn(true);
        assertEquals(2.5, storms.coldFactor(player));
    }

    @Test
    void givenKinds_whenColdFactor_thenBlizzardColdest() {
        assertEquals(1, WinterStorms.coldFactor(null, OPTIONS));
        assertEquals(1.6, WinterStorms.coldFactor(WinterStorms.Kind.SNOWSTORM, OPTIONS));
        assertEquals(2.5, WinterStorms.coldFactor(WinterStorms.Kind.BLIZZARD, OPTIONS));
        assertTrue(new WinterStorms.Storm(WinterStorms.Kind.BLIZZARD, 0, 10, 20).running(15));
    }
}
