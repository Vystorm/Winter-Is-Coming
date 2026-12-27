package at.vystorm.winter;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition.Target;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Fresh installs start with every gameplay switch off (Core 0.84.0 reads the "gameplay" section of setup.yml). */
class SetupGameplayTest {
    static final Path RESOURCES = Path.of("src/main/resources");
    static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");

    /** Everything that changes how the game plays. */
    static final List<String> GAMEPLAY = List.of(
            "snow.enabled", "snow.spring-thaw.enabled", "snow.cover-leaves", "snow.cover-small-plants", "snow.remove-tall-plants",
            "snow.ramps", "snow.cover-stairs-and-slabs", "snow.drifts.enabled", "snow.soft-edges.enabled", "snow.wind-blown.enabled",
            "frost.enabled", "weather.enabled", "cold.enabled", "cold.damage", "cold.hot-meals.enabled", "cold.warm-hands.enabled",
            "cold.reserve.enabled", "storms.enabled", "storms.darkness", "blizzard-zones.enabled", "spawns.enabled",
            "sledding.enabled", "sledding.runs.enabled", "holidays.enabled", "holidays.countdown.enabled", "holidays.advent",
            "holidays.christmas", "holidays.new-year", "holidays.fireworks", "advent-calendar.enabled", "advent-calendar.catch-up",
            "advent-calendar.join-reminder", "community-missions.enabled", "world-events.enabled", "seasons.enabled",
            "frost.brittle-ice.enabled", "snow.icicles.enabled", "cold.freezing-effect.enabled", "frostbites.enabled",
            "advent-calendar.deep-freeze.enabled", "crops.enabled");

    /** Booleans that stay as shipped: menus, admin tools, visuals, comfort, protection of regions, opt-in minigames. */
    static final List<String> NOT_GAMEPLAY = List.of(
            "hub-mode.enabled", "snow.wind-blown.leaves-block", "protection.protect-core-regions", "weather.packet-snow",
            "weather.warm-biome-particles", "cold.breath", "cold.warnings", "snowball-fight.enabled",
            "snowball-fight.hit-chill.enabled", "snowball-fight.duels.enabled", "lamps.enabled", "season-spots.enabled",
            "season-spots.only-inside", "blizzard-zones.show-edges", "event-chat.enabled", "build-mode.enabled",
            "build-mode.halo.enabled", "build-mode.under-blocks.enabled", "snowfall.enabled", "snowfall.only-under-sky",
            "snowfall.only-in-winter", "admin-menu.enabled", "date-tools.enabled", "tutorial.enabled", "rankings.enabled", "aurora.enabled");

    static SetupDefinition.Gameplay gameplay() throws Exception {
        return SetupDefinition.fromResources(RESOURCES).gameplay();
    }

    @Test void declaresEveryGameplaySwitch() throws Exception {
        var gameplay = gameplay();
        assertFalse(gameplay.groups().isEmpty());
        for (String path : GAMEPLAY)
            assertTrue(gameplay.switches().contains(new Target("config.yml", path)), path);
        assertEquals(GAMEPLAY.size(), gameplay.switches().size(), "no switch outside the list");
    }

    @Test void freshInstallHasEverySwitchOff() throws Exception {
        var inert = gameplay().inertValues();
        for (String path : GAMEPLAY) assertEquals(false, inert.get(new Target("config.yml", path)), path);
    }

    @Test void everyBooleanOfTheShippedConfigIsDecided() {
        var config = YamlConfiguration.loadConfiguration(RESOURCES.resolve("config.yml").toFile());
        Set<String> decided = new HashSet<>(GAMEPLAY);
        decided.addAll(NOT_GAMEPLAY);
        for (String key : config.getKeys(true))
            if (config.isBoolean(key)) assertTrue(decided.contains(key), "new boolean, decide gameplay or not: " + key);
        for (String key : NOT_GAMEPLAY) assertTrue(config.isBoolean(key), "stale entry: " + key);
    }

    @Test void groupsAndPresetsAreComplete() throws Exception {
        var gameplay = gameplay();
        Set<String> ids = new HashSet<>();
        for (var group : gameplay.groups()) {
            assertTrue(ids.add(group.id()), group.id());
            for (String lang : LANGUAGES) {
                assertFalse(group.label().getOrDefault(lang, "").isBlank(), group.id() + " label " + lang);
                assertFalse(group.description().getOrDefault(lang, "").isBlank(), group.id() + " description " + lang);
            }
        }
        assertTrue(gameplay.groups().stream().anyMatch(SetupDefinition.Group::recommended));
        assertFalse(gameplay.presets().isEmpty());
        for (var preset : gameplay.presets()) {
            for (String lang : LANGUAGES) assertFalse(preset.label().getOrDefault(lang, "").isBlank(), preset.id() + " " + lang);
            for (String group : preset.groups()) assertTrue(ids.contains(group), preset.id() + " -> " + group);
        }
        assertEquals(Set.of("snow", "weather"), Set.copyOf(gameplay.preset("look").groups()));
    }
}
