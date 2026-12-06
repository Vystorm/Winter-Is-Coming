package at.vystorm.winter.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.junit.jupiter.api.Test;

class SettledShelterTest {
    @Test
    void aShelteredRecordStillGetsReconciledAfterItsRoundSettlesWithoutAPlaceEvent() {
        WinterPlugin plugin = mock(WinterPlugin.class, RETURNS_DEEP_STUBS);
        WinterSettings settings = plugin.settings();
        when(settings.maxMillis()).thenReturn(1.0);
        when(settings.oldDefaultCounts()).thenReturn(true);
        when(settings.windBlown()).thenReturn(WinterSettings.WindBlown.DEFAULTS);
        when(settings.timed()).thenReturn(true);
        when(plugin.switches().touchesSnow(false)).thenReturn(true);
        TrackedBlocks journal = mock(TrackedBlocks.class);
        long[] nanos = {0};
        WinterTerrain terrain = spy(new WinterTerrain(plugin, journal, mock(ChunkRecordStorage.class), null,
                new TimeBudget(() -> nanos[0])));
        doReturn(true).when(terrain).windOn(settings);
        World world = mock(World.class);
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getHighestBlockYAt(0, 0, HeightMap.MOTION_BLOCKING)).thenReturn(3);
        Block roof = mock(Block.class);
        when(roof.getType()).thenReturn(Material.STONE);
        when(world.getBlockAt(0, 3, 0)).thenReturn(roof);
        Block snow = mock(Block.class);
        when(snow.getWorld()).thenReturn(world);
        when(snow.getType()).thenReturn(Material.SNOW);
        when(world.getBlockAt(0, 0, 0)).thenReturn(snow);
        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        var chunkId = new TrackedBlocks.ChunkId(id, 0, 0);
        when(journal.count(chunkId)).thenReturn(1);
        when(journal.nextActive(eq(chunkId), anyInt())).thenReturn(0);
        when(journal.keyAt(chunkId, 0)).thenReturn(new TrackedBlocks.Key(id, 0, 0, 0));
        boolean[] closed = {false};
        int[] layers = {4};
        doAnswer(call -> {
            nanos[0] += 100_000;
            if (layers[0] == 0 || !terrain.sheltered(snow, settings) || !closed[0]) return false;
            layers[0]--;
            return true;
        }).when(terrain).reconcile(snow, settings, false);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            terrain.load(chunk);
            for (int tick = 0; tick < 100 && terrain.settledChunks() == 0; tick++) {
                long before = nanos[0];
                terrain.cycle();
                assertTrue(nanos[0] - before <= 1_000_000L, "rechecks and normal visits share the millisecond");
            }
            assertEquals(1, terrain.settledChunks());
            long start = nanos[0];
            for (int tick = 0; tick < 320; tick++) terrain.cycle();
            assertEquals(20 * 100_000L, nanos[0] - start, "one cone per 16 ticks across the settled world");
            closed[0] = true; // /fill sends no place event
            for (int tick = 0; tick < 7200 && layers[0] > 0; tick++) {
                terrain.cycle();
            }
            assertEquals(0, layers[0]);
        }
    }
}
