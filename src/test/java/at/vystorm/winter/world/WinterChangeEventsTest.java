package at.vystorm.winter.world;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import at.vystorm.winter.WinterPlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 1.30.0: block changes that really happened reach the terrain, so their chunks get work again. */
class WinterChangeEventsTest {
    private final Plugin other = EventStageTesting.plugin("AnotherPlugin");
    private WinterTerrain terrain;
    private WinterListeners listeners;
    private Block block, second;
    private EventStageTesting harness;

    @BeforeEach
    void setUp() {
        WinterPlugin plugin = mock(WinterPlugin.class);
        when(plugin.owner()).thenReturn(EventStageTesting.plugin("WinterIsComing"));
        when(plugin.isEnabled()).thenReturn(true);
        terrain = mock(WinterTerrain.class);
        listeners = new WinterListeners(plugin, terrain);
        World world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        block = mock(Block.class);
        second = mock(Block.class);
        for (Block b : List.of(block, second)) {
            when(b.getWorld()).thenReturn(world);
            when(b.getRelative(BlockFace.UP)).thenReturn(mock(Block.class));
            when(b.getType()).thenReturn(Material.STONE);
        }
        harness = EventStageTesting.detached();
        listeners.handleChangeEvents(harness.stages());
    }

    @Test
    void givenAnExplosion_whenItHappens_thenEveryBlockOfItIsReported() {
        EntityExplodeEvent explosion = mock(EntityExplodeEvent.class);
        when(explosion.blockList()).thenReturn(new ArrayList<>(List.of(block, second)));
        harness.fire(explosion);
        verify(terrain).changed(block, Material.AIR);
        verify(terrain).changed(second, Material.AIR);
    }

    @Test
    void givenAnExplosionAnotherPluginCancels_whenFired_thenNothingIsReported() {
        EntityExplodeEvent explosion = mock(EntityExplodeEvent.class);
        when(explosion.blockList()).thenReturn(new ArrayList<>(List.of(block)));
        when(explosion.isCancelled()).thenReturn(true);
        harness.handle(other, EntityExplodeEvent.class, EventStage.PROTECT, event -> event.setCancelled(true));
        harness.fire(explosion);
        verify(terrain, never()).changed(any(), any());
    }

    @Test
    void givenTheWintersOwnSnow_whenItForms_thenItDoesNotUnsettleItsChunkButForeignForming_does() {
        BlockState ice = mock(BlockState.class);
        when(ice.getType()).thenReturn(Material.OBSIDIAN);
        when(terrain.applying()).thenReturn(true);
        harness.fire(new BlockFormEvent(block, ice));
        verify(terrain, never()).changed(any(), any());
        when(terrain.applying()).thenReturn(false);
        harness.fire(new BlockFormEvent(block, ice));
        verify(terrain).changed(block, Material.OBSIDIAN);
    }

    @Test
    void givenACrop_whenItOnlyGetsOlder_thenNothingIsReportedButANewBlockIs() {
        BlockState wheat = mock(BlockState.class);
        when(block.getType()).thenReturn(Material.WHEAT);
        when(wheat.getType()).thenReturn(Material.WHEAT);
        listeners.grow(new BlockGrowEvent(block, wheat));
        verify(terrain, never()).changed(any(), any());
        BlockState cane = mock(BlockState.class);
        when(second.getType()).thenReturn(Material.AIR);
        when(cane.getType()).thenReturn(Material.SUGAR_CANE);
        listeners.grow(new BlockGrowEvent(second, cane));
        verify(terrain).changed(second, Material.SUGAR_CANE);
    }
}
