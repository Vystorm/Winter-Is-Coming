package at.vystorm.winter;

import java.time.LocalDate;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LiteModeTest {
    @Test void snowCoversOpenGroundInWinterAndThawsByMarch() {
        assertTrue(LiteMode.covered(LiteMode.intensity(LocalDate.of(2026, 12, 24)), 10, 20));
        assertFalse(LiteMode.covered(LiteMode.intensity(LocalDate.of(2027, 3, 1)), 10, 20));
        assertFalse(LiteMode.covered(LiteMode.intensity(LocalDate.of(2026, 7, 1)), 10, 20));
    }

    @Test void moreColumnsGetSnowAsWinterBuildsAndLoseItDuringThaw() {
        int early = snowColumns(LocalDate.of(2026, 11, 20));
        int peak = snowColumns(LocalDate.of(2026, 12, 24));
        int thaw = snowColumns(LocalDate.of(2027, 2, 20));
        assertTrue(early > 0 && early < peak);
        assertEquals(256, peak);
        assertTrue(thaw > 0 && thaw < peak);
    }

    private static int snowColumns(LocalDate date) {
        double intensity = LiteMode.intensity(date);
        int count = 0;
        for (int x = 0; x < 256; x++) if (LiteMode.covered(intensity, x, 0)) count++;
        return count;
    }

    @Test void winterPlacesOneTrackedLayerAndSpringRemovesIt() {
        WinterBootstrap plugin = mock(WinterBootstrap.class);
        when(plugin.getName()).thenReturn("WinterIsComing");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        World world = mock(World.class);
        Chunk chunk = mock(Chunk.class);
        Block ground = mock(Block.class);
        Block target = mock(Block.class);
        BlockData air = mock(BlockData.class), snow = mock(BlockData.class);
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(world.getName()).thenReturn("world");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getChunkAt(0, 0)).thenReturn(chunk);
        when(chunk.getWorld()).thenReturn(world);
        when(chunk.isLoaded()).thenReturn(true);
        when(chunk.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        when(world.getHighestBlockAt(anyInt(), anyInt(), eq(HeightMap.WORLD_SURFACE))).thenReturn(ground);
        when(ground.getType()).thenReturn(Material.DIRT);
        when(ground.getRelative(BlockFace.UP)).thenReturn(target);
        when(target.getWorld()).thenReturn(world);
        when(target.getType()).thenReturn(Material.AIR);
        when(target.getBlockData()).thenReturn(air);
        when(air.getAsString()).thenReturn("minecraft:air");
        when(snow.getAsString()).thenReturn("minecraft:snow[layers=1]");
        when(snow.isSupported(target)).thenReturn(true);
        when(world.getBlockAt(0, 0, 0)).thenReturn(target);
        doAnswer(call -> {
            when(target.getBlockData()).thenReturn(snow);
            when(target.getType()).thenReturn(Material.SNOW);
            return null;
        }).when(target).setBlockData(snow, false);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            bukkit.when(() -> Bukkit.createBlockData(Material.SNOW)).thenReturn(snow);
            LiteMode lite = new LiteMode(plugin);
            lite.load(new ChunkLoadEvent(chunk, false));
            lite.tick(LocalDate.of(2026, 12, 24));
            verify(target).setBlockData(snow, false);
            verify(target, never()).setType(Material.AIR, false);
            lite.tick(LocalDate.of(2027, 3, 1));
            verify(target).setType(Material.AIR, false);
        }
    }

    @Test void onlyTheShippedOverworldGetsSnow() {
        assertTrue(LiteMode.eligible("world", World.Environment.NORMAL));
        assertFalse(LiteMode.eligible("world", World.Environment.NETHER));
        assertFalse(LiteMode.eligible("creative", World.Environment.NORMAL));
    }

    @Test void versionGateUsesNumericComponents() {
        assertTrue(WinterBootstrap.supported("0.65.0"));
        assertTrue(WinterBootstrap.supported("0.79"));
        assertTrue(WinterBootstrap.supported("1.0.0"));
        assertFalse(WinterBootstrap.supported("0.9.9"));
        assertFalse(WinterBootstrap.supported("unknown"));
    }
}
