package at.vystorm.winter;

import at.vystorm.winter.storage.SledRuns;
import at.vystorm.winter.world.SleddingMath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.bukkit.World;
import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Player;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import at.vystorm.winter.world.Sledding;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SleddingTest {
    @TempDir Path folder;

    @Test
    void givenSnow_whenSpeeding_thenFasterDownhillAndCapped() {
        assertEquals(0.01, SleddingMath.speed(0.01, 1.6, true, 0.7), 1e-9, "standing still stays still");
        double flat = SleddingMath.speed(0.3, 1.6, false, 0.7), down = SleddingMath.speed(0.3, 1.6, true, 0.7);
        assertTrue(flat > 0.3 && down > flat);
        assertEquals(0.7, SleddingMath.speed(0.69, 4.0, true, 0.7), 1e-9);
        assertEquals(0.9, SleddingMath.speed(0.9, 1.6, true, 0.7), 1e-9, "never slows a faster boat down");
        assertEquals(0.3, SleddingMath.speed(0.3, 1.0, false, 0.7), 1e-9, "multiplier 1 on flat snow changes nothing");
    }

    @Test
    void givenTimes_whenRecorded_thenOnlyBestPerPlayerSorted() {
        SledRuns runs = new SledRuns(folder.resolve("sledruns.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertTrue(runs.start("alpine", "world", 0, 80, 0));
        assertTrue(runs.finish("alpine", "world", 100, 40, 0));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertEquals(new SledRuns.Result(1, true), runs.record("alpine", a, "Alex", 42_000));
        assertEquals(new SledRuns.Result(1, true), runs.record("alpine", b, "Bo", 40_000));
        assertEquals(new SledRuns.Result(2, false), runs.record("alpine", a, "Alex", 45_000));
        assertEquals(new SledRuns.Result(1, true), runs.record("alpine", a, "Alex", 39_500));
        var best = new SledRuns(folder.resolve("sledruns.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT).run("alpine").orElseThrow().best;
        assertEquals(2, best.size());
        assertEquals("Alex", best.get(0).name);
        assertEquals(39_500, best.get(0).millis);
    }

    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void occupiedBoatOnlyStartsOnEntryAndKeepsItsRun(boolean enabled) {
        var world = mock(World.class);
        when(world.getName()).thenReturn("ridge");
        var ground = mock(Block.class);
        when(ground.getType()).thenReturn(Material.DIRT);
        when(world.getBlockAt(any(Location.class))).thenReturn(ground);
        var boat = mock(Boat.class);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(boat.getPassengers()).thenReturn(java.util.List.of(player));
        var host = mock(Sledding.Host.class);
        when(host.sleddingOptions()).thenReturn(new Sledding.Options(enabled,1.6,0.7,true));
        when(host.flags()).thenReturn(WinterFlags.NONE);
        var runs = new SledRuns(folder.resolve("tracks.json"),Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        for (String name : java.util.List.of("first","second")) {
            runs.start(name,"ridge",name.equals("first") ? 0 : 20,70,0);
            runs.finish(name,"ridge",100,70,0);
        }
        when(host.sledRuns()).thenReturn(runs);
        var sled = new Sledding(null,host);
        var outside = new Location(world,-10,70,0);
        var first = new Location(world,0,70,0);
        var second = new Location(world,20,70,0);
        when(boat.getLocation()).thenReturn(first);
        sled.move(new VehicleMoveEvent(boat,first,first));
        verify(host,never()).sledMessage(player,"sled.started","run","first");
        sled.move(new VehicleMoveEvent(boat,outside,first));
        sled.move(new VehicleMoveEvent(boat,first,second));
        verify(host,times(enabled ? 1 : 0)).sledMessage(player,"sled.started","run","first");
        verify(host,never()).sledMessage(player,"sled.started","run","second");
    }

    @Test void personalBestOutsideBoardSurvivesRestart() {
        Path path = folder.resolve("runs.json");
        var files = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        SledRuns runs = new SledRuns(path, files);
        runs.start("a", "world", 0, 0, 0);
        for (int i = 0; i < 10; i++) runs.record("a", UUID.randomUUID(), "fast", 100+i);
        UUID rider = UUID.randomUUID();
        assertTrue(runs.record("a", rider, "slow", 1000).personalBest());
        assertFalse(new SledRuns(path, files).record("a", rider, "slow", 1001).personalBest());
    }

    @Test
    void givenFinishInOtherWorld_whenSet_thenRefused() {
        SledRuns runs = new SledRuns(folder.resolve("sledruns.json"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertFalse(runs.finish("ghost", "world", 0, 0, 0));
        runs.start("alpine", "world", 0, 80, 0);
        assertFalse(runs.finish("alpine", "world_nether", 0, 0, 0));
        assertTrue(runs.delete("alpine"));
        assertFalse(runs.delete("alpine"));
    }

    @Test
    void givenNamesAndTimes_whenFormatted_thenReadable() {
        assertEquals("alpine-2", SledRuns.name(" Alpine-2 "));
        assertNull(SledRuns.name("bad name"));
        assertNull(SledRuns.name("x".repeat(25)));
        assertEquals("42.10 s", SledRuns.format(42_100));
        assertEquals("1:02.35", SledRuns.format(62_350));
    }
}
