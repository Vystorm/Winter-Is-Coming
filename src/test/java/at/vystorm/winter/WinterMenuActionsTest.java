package at.vystorm.winter;

import at.vystorm.winter.menu.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import at.vystorm.winter.storage.SledRuns;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WinterMenuActionsTest {
    private static void set(WinterPlugin plugin, String field, Object value) throws Exception {
        var f = WinterPlugin.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(plugin, value);
    }

    @Test void pageBoundariesIncludeEveryRunUpToTheLimit() {
        assertEquals(0, WinterLists.lastPage(0));
        assertEquals(0, WinterLists.lastPage(18));
        assertEquals(1, WinterLists.lastPage(19));
        assertEquals(3, WinterLists.lastPage(SledRuns.MAX_RUNS));
    }

    @Test void playerButtonsUseCommandServicesAndRecheckAccess() {
        WinterPlugin plugin = mock(WinterPlugin.class);
        var menu = spy(new WinterPlayerMenu(plugin, mock(API.class)));
        Player player = mock(Player.class);
        for (var link : WinterPlayerMenu.Link.values()) {
            if (link == WinterPlayerMenu.Link.SURRENDER) continue;
            doReturn(true).when(menu).available(player, link);
            menu.chestAction(player, link.slot, null);
        }
        verify(plugin).commandStorm(player, null);
        verify(plugin).commandWarmth(player);
        verify(plugin).commandMissions(player);
        verify(plugin).commandCalendar(player);
        verify(plugin).commandSnowball(player);
        verify(plugin).commandSled(player, "list", null);
        doReturn(false).when(menu).available(player, WinterPlayerMenu.Link.SCORES);
        menu.follow(player, WinterPlayerMenu.Link.SCORES);
        verify(plugin, times(1)).commandSnowball(player);
    }

    @Test void destructiveSledEditsWaitForConfirmationAndRecheckTheBoard() throws Exception {
        var plugin = spy(new WinterPlugin(mock(WinterBootstrap.class)));
        var runs = mock(SledRuns.class);
        var lang = mock(Lang.class);
        set(plugin, "sledRuns", runs);
        set(plugin, "lang", lang);
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        var world = mock(World.class);
        when(world.getName()).thenReturn("alpine");
        when(player.getLocation()).thenReturn(new Location(world, 1, 2, 3));
        var run = new SledRuns.Run();
        run.world = "alpine";
        run.best.add(new SledRuns.Time(UUID.randomUUID().toString(), "Sam", 1000));
        when(runs.run("hill")).thenReturn(java.util.Optional.of(run));
        var submit = ArgumentCaptor.forClass(Runnable.class);
        doNothing().when(plugin).confirmAdmin(eq(player), nullable(String.class), submit.capture());
        plugin.commandSled(player, "create", "hill");
        verify(runs, never()).start(anyString(), anyString(), anyDouble(), anyDouble(), anyDouble());
        plugin.commandSled(player, "finish", "hill");
        verify(runs, never()).finish(anyString(), anyString(), anyDouble(), anyDouble(), anyDouble());
        submit.getValue().run();
        verify(runs).finish("hill", "alpine", 1, 2, 3);
        plugin.commandSled(player, "delete", "hill");
        verify(runs, never()).delete(anyString());
        run.best.clear();
        submit.getValue().run();
        verify(runs, never()).delete(anyString());
    }

    @Test void spotReplacementAndRemovalWaitForApproval(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        var plugin = spy(new WinterPlugin(mock(WinterBootstrap.class)));
        var zones = new at.vystorm.winter.world.SnowZones(folder.resolve("spots.yml"),
                Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        set(plugin, "zones", zones);
        set(plugin, "lang", mock(Lang.class));
        Player player = mock(Player.class);
        when(player.hasPermission("winter.admin")).thenReturn(true);
        var world = mock(World.class);
        UUID id = UUID.randomUUID();
        when(world.getUID()).thenReturn(id);
        when(world.getName()).thenReturn("ridge");
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 10, 70, 20));
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.getWorld(id)).thenReturn(world);
            var submit = ArgumentCaptor.forClass(Runnable.class);
            doNothing().when(plugin).confirmAdmin(eq(player), nullable(String.class), submit.capture());
            plugin.commandSpot(player, "add", "ridge", 32);
            plugin.commandSpot(player, "add", "RIDGE", 64);
            assertEquals("ridge 10, 20, r32", WinterPlugin.spotLocation(zones.spots().get("ridge")));
            submit.getValue().run();
            assertEquals(64, zones.spots().get("ridge").radius());
            plugin.commandSpot(player, "remove", "ridge", null);
            assertTrue(zones.spots().containsKey("ridge"));
            submit.getValue().run();
            assertTrue(zones.spots().isEmpty());
        }
    }

    @Test void surrenderButtonRequiresAnActiveDuelAndExplicitConfirmation() {
        WinterPlugin plugin = mock(WinterPlugin.class);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        when(plugin.duelsOn()).thenReturn(true);
        var core = mock(API.class, RETURNS_DEEP_STUBS);
        var menu = new WinterPlayerMenu(plugin, core);
        var fight = new SnowballFight(plugin, null, core);
        when(plugin.snowballFight()).thenReturn(fight);
        Player player = mock(Player.class);
        when(player.hasPermission("winter.snowball")).thenReturn(true);
        UUID id = UUID.randomUUID(), opponent = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var surrender = WinterPlayerMenu.Link.SURRENDER;
        assertFalse(menu.available(player, surrender));
        long now = System.currentTimeMillis();
        fight.duels().challenge(id, opponent, now, 10, 60_000);
        fight.duels().challenge(opponent, id, now, 10, 60_000);
        assertTrue(menu.available(player, surrender));
        menu.follow(player, surrender);
        verify(plugin, never()).commandSurrender(player);
        var submit = ArgumentCaptor.forClass(Runnable.class);
        verify(core.dialogs()).confirm(any(), eq(player), nullable(String.class), nullable(String.class), submit.capture(), any(), any());
        submit.getValue().run();
        verify(plugin).commandSurrender(player);
    }

    @Test void immediateConsoleActionsRequireAdminPermission() throws Exception {
        var plugin = new WinterPlugin(mock(WinterBootstrap.class));
        set(plugin, "lang", mock(Lang.class));
        CommandSender sender = mock(CommandSender.class);
        var apply = mock(Runnable.class);
        plugin.confirmAdmin(sender, "Thaw", apply);
        verifyNoInteractions(apply);
        when(sender.hasPermission("winter.admin")).thenReturn(true);
        plugin.confirmAdmin(sender, "Thaw", apply);
        verify(apply).run();
    }
}
