package at.vystorm.winter;

import java.util.List;
import java.util.TreeSet;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

/** Startup preset. Config editors always see the owner's original settings. */
record HubMode(boolean enabled, List<String> keep) {
    static final List<String> OPTIONAL = List.of("build-mode", "cold", "community-missions", "frost", "lamps",
            "rankings", "season-spots", "seasons", "sledding", "snowball-fight", "spawns", "storms",
            "tutorial", "weather", "world-events");

    static HubMode read(FileConfiguration config) {
        var kept = new TreeSet<>(config.getStringList("hub-mode.keep"));
        kept.retainAll(OPTIONAL);
        return new HubMode(config.getBoolean("hub-mode.enabled"), List.copyOf(kept));
    }

    boolean allows(String feature) {
        return !enabled || keep.contains(feature);
    }

    FileConfiguration apply(FileConfiguration config) {
        if (!enabled && !config.getBoolean("hub-mode.enabled")) return config;
        var effective = new YamlConfiguration();
        if (config.getDefaults() != null) effective.setDefaults(config.getDefaults());
        // Bukkit accessors with explicit fallback arguments only read local values.
        for (String path : config.getKeys(true)) {
            if (config.isConfigurationSection(path)) effective.createSection(path);
            else effective.set(path, config.get(path));
        }
        effective.set("hub-mode.enabled", enabled);
        if (!enabled) return effective;
        effective.set("snowfall.enabled", true);
        for (String path : WinterSwitches.allPaths()) {
            String group = path.substring(0, path.indexOf('.'));
            if (OPTIONAL.contains(group)) {
                if (!allows(group)) effective.set(path, false);
                else if (path.equals(group + ".enabled")) effective.set(path, true);
            }
        }
        String budget = "performance.max-millis-per-tick";
        if (config.getDouble(budget, 1.0) == 1.0) effective.set(budget, 0.5);
        return effective;
    }
}
