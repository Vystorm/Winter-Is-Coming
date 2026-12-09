package at.vystorm.winter;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit entry point. Starts the Core-backed implementation, which checks the Core version itself (0.84.0). */
public final class WinterBootstrap extends JavaPlugin {
    interface Mode {
        void onEnable();
        void onDisable();
    }

    private Mode mode;

    /** Returns the Core-backed implementation, or null before it started or after shutdown. */
    public Object fullPlugin() {
        return mode;
    }

    @Override public InputStream getResource(String name) {
        var input = super.getResource(name);
        if (!"setup.yml".equals(name) || input == null) return input;
        try (input) {
            var json = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            var worlds = getServer().getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL)
                    .map(World::getName).sorted().toList();
            // Core asks for setup.yml in its own onEnable, before it writes a fresh config.yml with the gameplay
            // features off: getConfig() here would cache the jar defaults (all on) for the whole run (1.33.0).
            var current = currentConfig();
            var configured = current.getStringList("worlds");
            String zone = current.getString("timezone", "Europe/Vienna");
            return setup(json, worlds, configured, zone, ZonedDateTime.now());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** The config file as it is on disk now (jar defaults while it is missing), without loading {@link #getConfig()}. */
    org.bukkit.configuration.file.YamlConfiguration currentConfig() {
        var file = new java.io.File(getDataFolder(), "config.yml");
        if (file.isFile()) return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        try (var jar = super.getResource("config.yml")) {
            if (jar != null) yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new InputStreamReader(jar, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // empty: the setup then simply has no configured worlds
        }
        return yaml;
    }

    static InputStream setup(JsonObject json, List<String> worlds,
            List<String> configured, String zone, ZonedDateTime now) {
        var questions = json.getAsJsonArray("questions");
        for (var element : questions) {
            var question = element.getAsJsonObject();
            if (question.get("id").getAsString().equals("timezone")) {
                question.addProperty("recommended", zone);
                var labels = question.getAsJsonObject("text");
                String local = now.format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm VV"));
                for (String language : labels.keySet()) labels.addProperty(language, labels.get(language).getAsString() + " (" + local + ")");
            }
        }
        List<List<String>> choices = new ArrayList<>();
        if (!worlds.isEmpty() && !configured.isEmpty()) choices.add(configured);
        for (String world : worlds) if (!choices.contains(List.of(world))) choices.add(List.of(world));
        // a choice needs at least two options: with one overworld that is already configured there is nothing to
        // choose, and a one-option question made Core 0.84.0 drop the whole setup.yml, gameplay included (1.33.0)
        if (choices.size() >= 2) {
            var question = json.getAsJsonObject("worldQuestion");
            var options = new JsonArray();
            var gson = new Gson();
            for (var choice : choices) {
                var option = new JsonObject();
                option.addProperty("id", "world" + options.size());
                var labels = new JsonObject();
                for (String language : question.getAsJsonObject("text").keySet()) labels.addProperty(language, String.join(", ", choice));
                option.add("label", labels);
                var set = new JsonObject();
                set.add("config.yml:worlds", gson.toJsonTree(choice));
                option.add("set", set);
                options.add(option);
            }
            question.add("options", options);
            if (configured.stream().noneMatch(worlds::contains))
                question.addProperty("recommended", "world" + choices.indexOf(List.of(worlds.getFirst())));
            questions.add(question);
        }
        json.remove("worldQuestion");
        return new ByteArrayInputStream(json.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Override public void onEnable() {
        // WinterPlugin.onEnable refuses a Core older than 0.84.0 and disables the plugin, as before the Lite mode.
        mode = new WinterPlugin(this);
        mode.onEnable();
    }

    @Override public void onDisable() {
        if (mode != null) mode.onDisable();
        mode = null;
    }

    Mode mode() { return mode; }
}
