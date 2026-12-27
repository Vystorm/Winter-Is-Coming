package at.vystorm.winter;

import static org.junit.jupiter.api.Assertions.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import static org.mockito.Mockito.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class WinterFlagsTest {
    @Test void missingCapabilityAllowsEveryCheckWithoutCallingCore() {
        WinterFlags flags = WinterFlags.register(false, null, null);
        for (var key : WinterFlags.Key.values()) {
            assertTrue(flags.allowed(key, null, null, false));
            assertTrue(flags.allowed(key, null, null, true));
        }
    }

    @Test void registrationUsesTheExpectedKindsAndLanguageReferences() {
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        WinterPlugin plugin = mock(WinterPlugin.class);
        var owner = mock(org.bukkit.plugin.Plugin.class);
        when(plugin.owner()).thenReturn(owner);
        Lang lang = mock(Lang.class);
        when(plugin.lang()).thenReturn(lang);
        when(lang.ref(anyString())).thenAnswer(call -> call.getArgument(0));
        var registry = core.area().flags();
        WinterFlags.register(true, plugin, core);

        for (String id : List.of("cold", "storms", "sledding", "snowball-fight", "build-halo", "lamps")) {
            String expectedKind = id.equals("storms") || id.equals("lamps") ? "WORLD" : "PLAYER";
            String label = "area-flag." + id;
            verify(registry).register(eq(owner), eq(id), argThat(kind -> kind.name().equals(expectedKind)),
                    eq(label), eq(label + "-desc"));
        }
        verifyNoMoreInteractions(registry);
    }

    @Test void everyLanguageContainsExactlyTheRegisteredLabelsAndDescriptions() throws Exception {
        var expected = new HashSet<String>();
        for (var key : WinterFlags.Key.values()) {
            expected.add(key.id);
            expected.add(key.id + "-desc");
        }
        for (String locale : List.of("de", "en", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            try (var reader = new InputStreamReader(getClass().getResourceAsStream("/lang/" + locale + ".yml"), StandardCharsets.UTF_8)) {
                var section = YamlConfiguration.loadConfiguration(reader).getConfigurationSection("area-flag");
                assertNotNull(section, locale);
                assertEquals(expected, section.getKeys(false), locale);
                for (String key : expected) assertFalse(section.getString(key).isBlank(), locale + "/" + key);
            }
        }
    }
}
