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
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class WinterBootstrap extends JavaPlugin {
    interface Mode {
        void onEnable();
        void onDisable();
    }

    private Mode mode;

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return mode instanceof LiteMode ? null : mode;
    }

    @Override public InputStream getResource(String name) {
        var input = super.getResource(name);
        if (!"setup.yml".equals(name) || input == null) return input;
        try (input) {
            var json = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            var worlds = getServer().getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NORMAL)
                    .map(World::getName).sorted().toList();
            var configured = getConfig().getStringList("worlds");
            String zone = getConfig().getString("timezone", "Europe/Vienna");
            return setup(json, worlds, configured, zone, ZonedDateTime.now());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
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
        if (!worlds.isEmpty()) {
            var question = json.getAsJsonObject("worldQuestion");
            var options = new JsonArray();
            var gson = new Gson();
            List<List<String>> choices = new ArrayList<>();
            if (!configured.isEmpty()) choices.add(configured);
            for (String world : worlds) if (!choices.contains(List.of(world))) choices.add(List.of(world));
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
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        mode = core != null && core.isEnabled() && supported(core.getDescription().getVersion())
                ? new WinterPlugin(this) : new LiteMode(this);
        mode.onEnable();
    }

    static boolean supported(String version) {
        var match = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)(?:\\.\\d+)*(?:[-+][\\w.-]+)?").matcher(version);
        if (!match.matches()) return false;
        try {
            return Integer.parseInt(match.group(1)) > 0 || Integer.parseInt(match.group(2)) >= 65;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    @Override public void onDisable() {
        if (mode != null) mode.onDisable();
        mode = null;
    }

    Mode mode() { return mode; }
}
