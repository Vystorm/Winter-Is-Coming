package at.vystorm.winter;

import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FullBootstrapTest {
    @Test void exposesTheActiveImplementation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) {
        var host = mock(WinterBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        doReturn(folder.toFile()).when(host).getDataFolder();
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(host).getLogger();
        doReturn("Fixture").when(host).getName();
        doReturn(server).when(host).getServer();
        when(server.getPluginManager()).thenReturn(plugins);
        try (var full = mockConstruction(WinterPlugin.class)) {
            host.onEnable();
            var started = full.constructed().getFirst();
            assertSame(started, host.fullPlugin());
            verify(started).onEnable();
            host.onDisable();
            verify(started).onDisable();
            assertNull(host.fullPlugin());
        }
    }

    /** Core reads setup.yml before it writes a fresh config: that must not load (and cache) getConfig(). */
    @Test void setupReadsTheConfigFileWithoutLoadingGetConfig(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        var host = mock(WinterBootstrap.class, CALLS_REAL_METHODS);
        doReturn(folder.toFile()).when(host).getDataFolder();
        java.nio.file.Files.writeString(folder.resolve("config.yml"), "worlds: [frozen]\ntimezone: UTC\n");
        var current = host.currentConfig();
        assertEquals(java.util.List.of("frozen"), current.getStringList("worlds"));
        assertEquals("UTC", current.getString("timezone"));
        verify(host, never()).getConfig();
        assertFalse(java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/at/vystorm/winter/WinterBootstrap.java"))
                .contains("getConfig()."), "getResource must not touch getConfig()");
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


    /** Core 0.84.0 rejected a whole setup.yml for a one-option question: one configured overworld asks nothing (1.33.0). */
    private static Vystorm.vystorm_core._uiMethods.settings.SetupDefinition strictSetup(java.util.List<String> worlds, java.util.List<String> configured) throws Exception {
        try (var input = FullBootstrapTest.class.getResourceAsStream("/setup.yml")) {
            var json = com.google.gson.JsonParser.parseReader(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            try (var setup = WinterBootstrap.setup(json, worlds, configured, "UTC", java.time.ZonedDateTime.parse("2026-12-01T10:15Z"))) {
                var text = new String(setup.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                var config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        new java.io.InputStreamReader(FullBootstrapTest.class.getResourceAsStream("/config.yml"), java.nio.charset.StandardCharsets.UTF_8));
                // strict parse: any invalid question would throw here
                return Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.parse(text,
                        target -> config.isConfigurationSection(target.path()) ? null : config.get(target.path()), secret -> false);
            }
        }
    }
    private static java.util.Optional<Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.Question> worldQuestion(
            Vystorm.vystorm_core._uiMethods.settings.SetupDefinition d) {
        return d.questions().stream().filter(q -> q.id().equals("worlds")).findFirst();
    }

    @Test void oneConfiguredOverworldLeavesTheWorldQuestionOutAndKeepsGameplay() throws Exception {
        var d = strictSetup(java.util.List.of("world"), java.util.List.of("world"));
        assertTrue(worldQuestion(d).isEmpty());
        assertTrue(d.gameplay().declared());
        assertFalse(d.questions().isEmpty());
    }
    @Test void oneOverworldWithoutConfiguredWorldsAsksNothingEither() throws Exception {
        var d = strictSetup(java.util.List.of("world"), java.util.List.of());
        assertTrue(worldQuestion(d).isEmpty());
        assertTrue(d.gameplay().declared());
    }
    @Test void noOverworldLeavesTheWorldQuestionOut() throws Exception {
        assertTrue(worldQuestion(strictSetup(java.util.List.of(), java.util.List.of("world"))).isEmpty());
    }
    @Test void oneOverworldThatIsNotConfiguredOffersBothAndRecommendsTheRealOne() throws Exception {
        var q = worldQuestion(strictSetup(java.util.List.of("survival"), java.util.List.of("world"))).orElseThrow();
        assertEquals(2, q.options().size());
        var recommended = q.option(q.recommended());
        assertEquals(java.util.List.of("survival"), recommended.set().values().iterator().next());
    }
    @Test void twoOverworldsAlwaysAsk() throws Exception {
        var q = worldQuestion(strictSetup(java.util.List.of("alpine", "world"), java.util.List.of("world"))).orElseThrow();
        assertEquals(2, q.options().size());
    }
}
