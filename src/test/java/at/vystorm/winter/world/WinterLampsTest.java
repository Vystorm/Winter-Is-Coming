package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;

import static org.mockito.Mockito.*;
import at.vystorm.winter.WinterFlags;
import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.storage.LampStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WinterLampsTest {
    @TempDir Path dir;

    @Test void coloursStayInRangeAlsoForNegativeCoordinates() {
        for (int x = -50; x < 50; x++) {
            int c = WinterLamps.colour(x, -60, -x * 7, 12345, 5);
            assertTrue(c >= 0 && c < 5);
        }
    }
    @Test void everyLampChangesWithTheStep() {
        assertNotEquals(WinterLamps.colour(1, 2, 3, 0, 5), WinterLamps.colour(1, 2, 3, 1, 5));
    }
    @Test void neighboursDiffer() {
        assertNotEquals(WinterLamps.colour(0, 64, 0, 0, 5), WinterLamps.colour(1, 64, 0, 0, 5));
    }
    @Test void colourModeParsesLeniently() {
        assertEquals(WinterLamps.ColorMode.PER_LAMP, WinterLamps.ColorMode.parse("per-lamp"));
        assertEquals(WinterLamps.ColorMode.PER_LAMP, WinterLamps.ColorMode.parse(" PER_LAMP "));
        assertEquals(WinterLamps.ColorMode.PER_CHUNK, WinterLamps.ColorMode.parse("per-chunk"));
        assertEquals(WinterLamps.ColorMode.SYNC, WinterLamps.ColorMode.parse("sync"));
        assertEquals(WinterLamps.ColorMode.SYNC, WinterLamps.ColorMode.parse("typo"));
        assertEquals(WinterLamps.ColorMode.SYNC, WinterLamps.ColorMode.parse(null));
    }
    @Test void syncModeIsExactlyTheOldFormula() {
        for (int x = -20; x < 20; x++) for (long step = 0; step < 30; step++)
            assertEquals(WinterLamps.colour(x, 64, x * 3, step, 5), WinterLamps.colour(WinterLamps.ColorMode.SYNC, x, 64, x * 3, step, 5));
    }
    @Test void perLampColoursAreFixedPerPositionAndInRange() {
        for (int x = -30; x < 30; x++) for (long step = 0; step < 50; step++) {
            int c = WinterLamps.colour(WinterLamps.ColorMode.PER_LAMP, x, -60, -x * 5, step, 5);
            assertTrue(c >= 0 && c < 5);
            assertEquals(c, WinterLamps.colour(WinterLamps.ColorMode.PER_LAMP, x, -60, -x * 5, step, 5), "deterministic");
        }
    }
    @Test void perLampLampsDoNotMoveInLockstep() {
        // Four lamps in a row: in sync mode the gaps between neighbours never change, per lamp they do.
        java.util.Set<java.util.List<Integer>> syncGaps = new java.util.HashSet<>(), lampGaps = new java.util.HashSet<>();
        for (long step = 0; step < 30; step++) {
            java.util.List<Integer> a = new java.util.ArrayList<>(), b = new java.util.ArrayList<>();
            for (int x = 0; x < 3; x++) {
                a.add(Math.floorMod(WinterLamps.colour(WinterLamps.ColorMode.SYNC, 101 + x, 70, 200, step, 5) - WinterLamps.colour(WinterLamps.ColorMode.SYNC, 100 + x, 70, 200, step, 5), 5));
                b.add(Math.floorMod(WinterLamps.colour(WinterLamps.ColorMode.PER_LAMP, 101 + x, 70, 200, step, 5) - WinterLamps.colour(WinterLamps.ColorMode.PER_LAMP, 100 + x, 70, 200, step, 5), 5));
            }
            syncGaps.add(a);
            lampGaps.add(b);
        }
        assertEquals(1, syncGaps.size());
        assertTrue(lampGaps.size() > 1, "per-lamp gaps change: " + lampGaps.size());
        java.util.Set<Integer> offsets = new java.util.HashSet<>();
        for (int x = 0; x < 40; x++) offsets.add(WinterLamps.colour(WinterLamps.ColorMode.PER_LAMP, x, 70, 0, 0, 5));
        assertEquals(5, offsets.size(), "every colour is used as a start colour");
    }
    @Test void perChunkSharesOneColourInsideAChunk() {
        for (long step = 0; step < 20; step++) {
            int c = WinterLamps.colour(WinterLamps.ColorMode.PER_CHUNK, 32, 70, 48, step, 5);
            assertEquals(c, WinterLamps.colour(WinterLamps.ColorMode.PER_CHUNK, 47, 5, 63, step, 5));
            assertEquals(c, WinterLamps.colour(WinterLamps.ColorMode.PER_CHUNK, 33, 90, 49, step, 5));
        }
        java.util.Set<Integer> chunks = new java.util.HashSet<>();
        for (int cx = 0; cx < 40; cx++) chunks.add(WinterLamps.colour(WinterLamps.ColorMode.PER_CHUNK, cx * 16, 70, 0, 0, 5));
        assertTrue(chunks.size() > 1);
    }
    @Test void onlyGlassCanBeALamp() {
        assertTrue(WinterLamps.lampMaterial(Material.GLASS));
        assertTrue(WinterLamps.lampMaterial(Material.RED_STAINED_GLASS));
        assertFalse(WinterLamps.lampMaterial(Material.GLASS_PANE));
        assertFalse(WinterLamps.lampMaterial(Material.STONE));
    }
    @Test void lampsSurviveARestartAndCanBeRemoved() {
        UUID world = UUID.randomUUID();
        String key = LampStore.key(world, -4, 70, 9);
        var store = new LampStore(dir.resolve("lamps.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        store.add(key);
        var again = new LampStore(dir.resolve("lamps.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertTrue(again.has(key));
        assertEquals(new LampStore.Position(world, -4, 70, 9), LampStore.parse(key));
        again.remove(key);
        assertEquals(0, new LampStore(dir.resolve("lamps.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT).size());
    }
    @Test void snowCoversSmallPlantsButNotTallOnes() {
        assertTrue(WinterTerrain.smallPlant(Material.SHORT_GRASS));
        assertTrue(WinterTerrain.smallPlant(Material.POPPY));
        assertFalse(WinterTerrain.smallPlant(Material.TALL_GRASS));
        assertFalse(WinterTerrain.smallPlant(Material.ROSE_BUSH));
        assertFalse(WinterTerrain.smallPlant(Material.WHEAT));
    }
    @Test void deniedLampSkipsColourPacketsAndKeepsRegistration() {
        WinterPlugin plugin = mock(WinterPlugin.class);
        when(plugin.runtimeConfig()).thenReturn(new YamlConfiguration());
        when(plugin.season()).thenReturn(new SeasonCalendar.State(1, "WINTER", 2026, "NONE", 0));
        World world = mock(World.class);
        UUID id = UUID.randomUUID();
        Block glass = mock(Block.class);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getBlockAt(2, 64, 4)).thenReturn(glass);
        when(glass.getType()).thenReturn(Material.GLASS);
        var flags = mock(WinterFlags.class);
        when(plugin.flags()).thenReturn(flags);
        var store = new LampStore(dir.resolve("lamps.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        store.add(LampStore.key(id, 2, 64, 4));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            new WinterLamps(plugin, store).tick();
            bukkit.verify(Bukkit::getOnlinePlayers, never());
        }
        verify(flags).allowed(WinterFlags.Key.LAMPS, null, new Location(world, 2, 64, 4), false);
        assertEquals(1, store.size());
    }

    @Test void selectionUsesTheEffectiveLampSwitch() {
        var plugin = mock(WinterPlugin.class);
        var saved = new YamlConfiguration();
        saved.set("lamps.enabled", false);
        when(plugin.getConfig()).thenReturn(saved);
        var active = new YamlConfiguration();
        active.set("lamps.enabled", true);
        when(plugin.runtimeConfig()).thenReturn(active);
        var player = mock(org.bukkit.entity.Player.class);
        when(player.hasPermission("winter.admin")).thenReturn(true);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class);
        when(plugin.lang()).thenReturn(lang);
        new WinterLamps(plugin, null).select(player, true);
        verify(lang).send(player, "lamp-not-glass");
        assertFalse(saved.getBoolean("lamps.enabled"));
    }

    @Test void lampBatchIsIdempotentAndChunkLoadOnlyRemovesMissingLocalGlass() {
        var plugin = mock(WinterPlugin.class);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        UUID id = UUID.randomUUID();
        var world = mock(World.class);
        when(world.getUID()).thenReturn(id);
        when(world.getMaxHeight()).thenReturn(320);
        var chunk = mock(org.bukkit.Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        var gone = mock(Block.class);
        when(gone.getType()).thenReturn(Material.AIR);
        when(chunk.getBlock(1,70,2)).thenReturn(gone);
        var store = new LampStore(dir.resolve("lamps.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        var here = LampStore.key(id,1,70,2);
        var other = LampStore.key(id,17,70,2);
        assertEquals(2,store.change(java.util.Set.of(here,other),true));
        assertEquals(0,store.change(java.util.Set.of(here,other),true));
        new WinterLamps(plugin,store).loaded(new org.bukkit.event.world.ChunkLoadEvent(chunk,false));
        assertEquals(java.util.List.of(other),store.keys());
    }

    @Test void brokenKeysAreIgnored() {
        assertNull(LampStore.parse("nope"));
        assertNull(LampStore.parse("a,b,c,d"));
    }
}
