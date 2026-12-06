package at.vystorm.winter;

import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteLinkageTest {
    @ParameterizedTest
    @ValueSource(strings = {"absent", "old", "disabled"})
    void enablesWithoutUsableCoreAndOnlyNotifiesOperators(String coreState) throws Exception {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.CoreApi"));
        var description = new PluginDescriptionFile(
                getClass().getResourceAsStream("/plugin.yml"));
        assertEquals(WinterBootstrap.class, Class.forName(description.getMain()));
        assertTrue(description.getSoftDepend().contains("vystorm_core"));
        assertFalse(description.getDepend().contains("vystorm_core"));

        WinterBootstrap plugin = mock(WinterBootstrap.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        PluginManager plugins = mock(PluginManager.class);
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        Logger logger = mock(Logger.class);
        doReturn("WinterIsComing").when(plugin).getName();
        doReturn(server).when(plugin).getServer();
        doReturn(logger).when(plugin).getLogger();
        when(server.getPluginManager()).thenReturn(plugins);
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getWorlds()).thenReturn(List.of());

        if (!coreState.equals("absent")) {
            Plugin core = mock(Plugin.class);
            when(plugins.getPlugin("vystorm_core")).thenReturn(core);
            when(core.isEnabled()).thenReturn(!coreState.equals("disabled"));
            when(core.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core",
                    coreState.equals("old") ? "0.64.9" : "0.79.0", "test.Core"));
        }
        plugin.onEnable();
        LiteMode lite = assertInstanceOf(LiteMode.class, plugin.mode());
        verify(logger).info(LiteMode.NOTICE);
        verify(plugins).registerEvents(lite, plugin);
        Player player = mock(Player.class);
        PlayerJoinEvent join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        lite.join(join);
        verify(player, never()).sendMessage(anyString());
        when(player.isOp()).thenReturn(true);
        lite.join(join);
        verify(player).sendMessage(LiteMode.NOTICE);
        plugin.onDisable();
        assertNull(plugin.mode());
    }
}
