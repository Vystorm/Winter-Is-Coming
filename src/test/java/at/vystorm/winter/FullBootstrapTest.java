package at.vystorm.winter;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FullBootstrapTest {
    @Test void exposesTheActiveImplementation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        var host = mock(WinterBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        var core = mock(Plugin.class);
        doReturn(folder.toFile()).when(host).getDataFolder();
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        doReturn("Fixture").when(host).getName();
        doReturn(server).when(host).getServer();
        when(server.getPluginManager()).thenReturn(plugins);
        when(plugins.getPlugin("vystorm_core")).thenReturn(core);
        when(core.isEnabled()).thenReturn(true);
        when(core.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core", "0.79.1", "test.Core"));
        try (var full = mockConstruction(WinterPlugin.class)) {
            host.onEnable();
            assertSame(full.constructed().getFirst(), host.fullPlugin());
            host.onDisable();
            assertNull(host.fullPlugin());
        }
        when(plugins.getPlugin("vystorm_core")).thenReturn(null);
        try (var lite = mockConstruction(LiteMode.class)) {
            host.onEnable();
            assertNull(host.fullPlugin());
            host.onDisable();
        }
    }

    @Test void setupIncludesLoadedOverworldsAndLocalTimeWithoutReplacingExistingChoices() throws Exception {
        try (var input = getClass().getResourceAsStream("/setup.yml")) {
            var json = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            var local = java.time.ZonedDateTime.parse("2026-12-01T10:15Z");
            try (var setup = WinterBootstrap.setup(json, java.util.List.of("alpine","ridge"), java.util.List.of("ridge"), "UTC", local)) {
                var text = new String(setup.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(text.contains("10:15"));
                assertTrue(text.contains("config.yml:worlds"));
                assertTrue(text.contains("alpine"));
                org.junit.jupiter.api.Assertions.assertDoesNotThrow(() ->
                        Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.parse(text, target -> {
                            var config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                                    new java.io.InputStreamReader(getClass().getResourceAsStream("/config.yml"),java.nio.charset.StandardCharsets.UTF_8));
                            return config.get(target.path());
                        }, secret -> false));
            }
        }
    }

}
