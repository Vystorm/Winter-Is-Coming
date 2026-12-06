package at.vystorm.winter.world;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Permanent blizzard zones (1.32.0): circles (with a height range) where it is always full winter with a blizzard of
 * its own strength, whatever the season of the world says. Saved in {@code blizzards.yml}; announced to Core's region
 * service as regions of kind {@value #REGION_KIND} by the plugin. Server thread; tested without a server.
 */
public final class BlizzardZones {
    public static final String REGION_KIND = "winter-blizzard";

    /** One setting of a zone's strength, with the values the menu steps through. */
    public enum Key {
        /** Snow flakes per second around a player inside (0..400). */
        DENSITY("density", List.of(0, 25, 50, 100, 150, 200, 300, 400)),
        /** Wind 0..1: pushes players outside along the wind and makes the flakes fly sideways. */
        WIND("wind", List.of(0.0, 0.1, 0.2, 0.35, 0.5, 0.75, 1.0)),
        /** Poor sight 0..1: snow close in front of the eyes, from 0.6 on also a dark pulse. */
        FOG("fog", List.of(0.0, 0.1, 0.2, 0.35, 0.5, 0.75, 1.0)),
        /** Fully frozen players take vanilla freeze damage inside, also with cold.damage off. */
        DAMAGE("damage", List.of(false, true)),
        /** Extra snow columns per second the zone lays on top of the normal passes (0..64). */
        BUILDUP("buildup", List.of(0, 1, 2, 4, 8, 16, 32, 64)),
        /** Volume of the howling wind (vanilla elytra sound), 0 = silent. */
        SOUND("sound", List.of(0.0, 0.1, 0.2, 0.35, 0.5, 0.75, 1.0));

        private final String path;
        private final List<Object> steps;
        Key(String path, List<?> steps) { this.path = path; this.steps = List.copyOf(steps); }
        public String path() { return path; }
        public List<Object> steps() { return steps; }
        public static Optional<Key> byPath(String text) {
            String wanted = String.valueOf(text).trim().toLowerCase(Locale.ROOT);
            for (Key key : values()) if (key.path.equals(wanted)) return Optional.of(key);
            return Optional.empty();
        }
        /** The next menu value, wrapping; a value between steps goes to the neighbouring step. */
        public Object step(Object current, int direction) {
            int at = steps.indexOf(current);
            if (at < 0) {
                double value = current instanceof Number n ? n.doubleValue() : current instanceof Boolean b && b ? 1 : 0;
                at = 0;
                for (int i = 0; i < steps.size(); i++) if (steps.get(i) instanceof Number n && n.doubleValue() <= value) at = i;
                if (direction < 0) return steps.get(at);
            }
            return steps.get(Math.floorMod(at + direction, steps.size()));
        }
    }

    /** How strong a zone's blizzard is. Values are clamped to their ranges. */
    public record Strength(int density, double wind, double fog, boolean damage, int buildup, double sound) {
        public Strength {
            density = Math.clamp(density, 0, 400);
            wind = clamp01(wind);
            fog = clamp01(fog);
            buildup = Math.clamp(buildup, 0, 64);
            sound = clamp01(sound);
        }
        public static final Strength LIGHT = new Strength(60, 0.2, 0.1, false, 2, 0.2);
        public static final Strength STRONG = new Strength(200, 0.5, 0.4, false, 8, 0.4);
        public static final Strength EXTREME = new Strength(400, 0.9, 0.8, true, 24, 0.7);
        public static Optional<Strength> preset(String name) {
            return switch (String.valueOf(name).trim().toLowerCase(Locale.ROOT)) {
                case "light" -> Optional.of(LIGHT);
                case "strong" -> Optional.of(STRONG);
                case "extreme" -> Optional.of(EXTREME);
                default -> Optional.empty();
            };
        }
        public Object get(Key key) {
            return switch (key) {
                case DENSITY -> density; case WIND -> wind; case FOG -> fog; case DAMAGE -> damage; case BUILDUP -> buildup; case SOUND -> sound;
            };
        }
        /** A copy with one value changed; text or typed values, throws IllegalArgumentException when unusable. */
        public Strength with(Key key, Object value) {
            String text = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
            return switch (key) {
                case DENSITY -> new Strength(intOf(value, text), wind, fog, damage, buildup, sound);
                case WIND -> new Strength(density, doubleOf(value, text), fog, damage, buildup, sound);
                case FOG -> new Strength(density, wind, doubleOf(value, text), damage, buildup, sound);
                case DAMAGE -> new Strength(density, wind, fog, boolOf(value, text), buildup, sound);
                case BUILDUP -> new Strength(density, wind, fog, damage, intOf(value, text), sound);
                case SOUND -> new Strength(density, wind, fog, damage, buildup, doubleOf(value, text));
            };
        }
        /** Flakes for one effect run of {@code ticks} server ticks (the per-second density spread over the runs). */
        public int flakesPerRun(int ticks) { return (int) Math.round(density * ticks / 20.0); }
        /** Horizontal push per effect run in blocks per tick for a player outside (0 without wind). */
        public double push() { return 0.06 * wind; }
        /** Flakes right in front of the eyes per run: the poor sight. */
        public int eyeFlakes() { return (int) Math.round(120 * fog); }
        /** A dark pulse (vanilla darkness) from fog 0.6 on. */
        public boolean darkens() { return fog >= 0.6; }
        /** Cold multiplier outside, on top of the season's: 1.5 calm up to 3.5 at full wind. */
        public double coldFactor() { return 1.5 + 2 * wind; }
        private static double clamp01(double v) { return Double.isFinite(v) ? Math.clamp(v, 0, 1) : 0; }
        private static int intOf(Object value, String text) { return value instanceof Number n ? n.intValue() : Integer.parseInt(text); }
        private static double doubleOf(Object value, String text) {
            double v = value instanceof Number n ? n.doubleValue() : Double.parseDouble(text);
            if (!Double.isFinite(v)) throw new IllegalArgumentException(text);
            return v;
        }
        private static boolean boolOf(Object value, String text) {
            if (value instanceof Boolean b) return b;
            return switch (text) { case "true", "on", "yes" -> true; case "false", "off", "no" -> false; default -> throw new IllegalArgumentException(text); };
        }
    }

    /** A zone: world, centre, radius, height range and strength. */
    public record Zone(UUID world, int x, int z, int radius, int minY, int maxY, Strength strength) {
        public boolean contains(UUID w, double px, double py, double pz) {
            double dx = px - x, dz = pz - z;
            return world.equals(w) && py >= minY && py <= maxY + 1 && dx * dx + dz * dz <= (double) radius * radius;
        }
        public boolean containsColumn(UUID w, double px, double pz) {
            double dx = px - x, dz = pz - z;
            return world.equals(w) && dx * dx + dz * dz <= (double) radius * radius;
        }
        public Zone with(Strength next) { return new Zone(world, x, z, radius, minY, maxY, next); }
    }

    private final Path file;
    private final AtomicFilesInterface files;
    private final TreeMap<String, Zone> zones = new TreeMap<>();
    private long revision;

    public BlizzardZones(Path file, AtomicFilesInterface files) {
        this.file = file;
        this.files = files;
        if (!Files.isRegularFile(file)) return;
        ConfigurationSection all = YamlConfiguration.loadConfiguration(file.toFile()).getConfigurationSection("zones");
        if (all != null) for (String name : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(name);
            if (s == null) continue;
            try {
                Strength strength = new Strength(s.getInt("density", Strength.STRONG.density()), s.getDouble("wind", Strength.STRONG.wind()),
                        s.getDouble("fog", Strength.STRONG.fog()), s.getBoolean("damage", false), s.getInt("buildup", Strength.STRONG.buildup()),
                        s.getDouble("sound", Strength.STRONG.sound()));
                zones.put(name, new Zone(UUID.fromString(s.getString("world", "")), s.getInt("x"), s.getInt("z"), Math.clamp(s.getInt("radius", 32), 4, 2000),
                        s.getInt("min-y", -64), s.getInt("max-y", 320), strength));
            } catch (IllegalArgumentException broken) { /* skip */ }
        }
    }

    public SortedMap<String, Zone> zones() { return Collections.unmodifiableSortedMap(zones); }
    /** Changes with every add, change or removal. */
    public long revision() { return revision; }

    /** The zone at this position (the smallest when zones overlap), empty outside every zone. */
    public Optional<Map.Entry<String, Zone>> at(UUID world, double x, double y, double z) {
        Map.Entry<String, Zone> best = null;
        for (var e : zones.entrySet())
            if (e.getValue().contains(world, x, y, z) && (best == null || e.getValue().radius() < best.getValue().radius())) best = e;
        return Optional.ofNullable(best);
    }

    /** True when a column lies in a zone of that world (ground level is not asked: the snow lies where the zone is). */
    public boolean coversColumn(UUID world, double x, double z) {
        for (Zone zone : zones.values()) if (zone.containsColumn(world, x, z)) return true;
        return false;
    }

    public boolean inWorld(UUID world) {
        for (Zone zone : zones.values()) if (zone.world().equals(world)) return true;
        return false;
    }

    public void put(String name, Zone zone) throws IOException { zones.put(name, zone); revision++; save(); }

    public boolean remove(String name) throws IOException {
        if (zones.remove(name) == null) return false;
        revision++;
        save();
        return true;
    }

    private void save() throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        zones.forEach((name, z) -> {
            String p = "zones." + name + ".";
            yaml.set(p + "world", z.world().toString());
            yaml.set(p + "x", z.x());
            yaml.set(p + "z", z.z());
            yaml.set(p + "radius", z.radius());
            yaml.set(p + "min-y", z.minY());
            yaml.set(p + "max-y", z.maxY());
            for (Key key : Key.values()) yaml.set(p + key.path(), z.strength().get(key));
        });
        Files.createDirectories(file.getParent());
        files.write(file, yaml);
    }
}
