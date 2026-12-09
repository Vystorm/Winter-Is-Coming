package at.vystorm.winter.world;

import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.potion.PotionEffectType;

/**
 * Content of the Minecraft 26.4 "Deep Freeze" drop (1.34.0): brittle ice, icicles, the frostbite, the Freezing effect
 * and the new blocks for the Advent calendar. Everything is looked up by its key when first asked, so the plugin
 * compiles against the 26.2 API and runs unchanged on 26.2, 26.3 and Paper 1.20.6, where every lookup is {@code null}
 * and the features that need it stay out of the way.
 */
public final class DeepFreeze {
    private DeepFreeze() {}

    private static volatile boolean resolved;
    private static Material brittleIce, icicle;
    private static EntityType frostbite;
    private static PotionEffectType freezing;

    private static void resolve() {
        if (resolved) return;
        synchronized (DeepFreeze.class) {
            if (resolved) return;
            brittleIce = material("BRITTLE_ICE");
            icicle = material("ICICLE");
            frostbite = entity("frostbite");
            freezing = effect("freezing");
            resolved = true;
        }
    }

    /** A material of this server by its name, or null (older server, or no server at all in unit tests). */
    public static Material material(String name) {
        try {
            return Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        } catch (RuntimeException | LinkageError none) {
            return null;
        }
    }

    private static EntityType entity(String key) {
        try {
            return Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(key));
        } catch (RuntimeException | LinkageError none) {
            return null;
        }
    }

    private static PotionEffectType effect(String key) {
        try {
            return Registry.EFFECT.get(NamespacedKey.minecraft(key));
        } catch (RuntimeException | LinkageError none) {
            return null;
        }
    }

    /** {@code minecraft:brittle_ice}, null before 26.4. */
    public static Material brittleIce() { resolve(); return brittleIce; }
    /** {@code minecraft:icicle}, null before 26.4. */
    public static Material icicle() { resolve(); return icicle; }
    /** {@code minecraft:frostbite}, null before 26.4. */
    public static EntityType frostbite() { resolve(); return frostbite; }
    /** {@code minecraft:freezing}, null before 26.4. */
    public static PotionEffectType freezing() { resolve(); return freezing; }

    public static boolean isBrittleIce(Material m) { return m != null && m == brittleIce(); }
    public static boolean isIcicle(Material m) { return m != null && m == icicle(); }
    /** Ice of the plugin's frost: normal ice, or brittle ice where the server has it. */
    public static boolean isIce(Material m) { return m == Material.ICE || isBrittleIce(m); }

    /** Brittle ice as the frost writes it: fresh, not cracked. */
    public static final String BRITTLE_ICE_DATA = "minecraft:brittle_ice[age=0]";
    public static final String ICE_DATA = "minecraft:ice";

    /**
     * The settings of the 26.4 features ({@code frostbites}, {@code frost.brittle-ice}, {@code snow.icicles},
     * {@code cold.freezing-effect}); the on/off switches themselves are {@code WinterSwitches} features.
     *
     * @param brittleEdge blocks of brittle ice at the outer edge of a frozen pond (the rest hardens to ice)
     * @param icicleMinIntensity winter strength from which icicles grow (below it they melt)
     * @param icicleShare share of the roof-edge cells with snow that get an icicle
     * @param icicleMaxLength longest icicle in blocks
     * @param frostbiteMinIntensity winter strength from which the weeks count as deep winter
     * @param frostbiteChance share of the zombies that turn at all
     * @param frostbiteSeconds seconds outside in the cold before a zombie turns
     * @param frostbiteMaxNearby most frostbites within {@link #NEARBY} blocks; more zombies stay zombies
     */
    public record Settings(int brittleEdge, double icicleMinIntensity, double icicleShare, int icicleMaxLength,
                           double frostbiteMinIntensity, double frostbiteChance, int frostbiteSeconds, int frostbiteMaxNearby) {
        public static final int NEARBY = 32;
        public static final Settings DEFAULTS = new Settings(3, 0.5, 0.45, 2, 0.9, 0.5, 30, 6);

        public static Settings read(ConfigurationSection c) {
            return new Settings(
                    clamp(c.getInt("frost.brittle-ice.edge-blocks", DEFAULTS.brittleEdge), 0, 64),
                    clamp(c.getDouble("snow.icicles.min-strength", DEFAULTS.icicleMinIntensity), 0, 1),
                    clamp(c.getDouble("snow.icicles.share", DEFAULTS.icicleShare), 0, 1),
                    clamp(c.getInt("snow.icicles.max-length", DEFAULTS.icicleMaxLength), 1, 4),
                    clamp(c.getDouble("frostbites.min-strength", DEFAULTS.frostbiteMinIntensity), 0, 1),
                    clamp(c.getDouble("frostbites.chance", DEFAULTS.frostbiteChance), 0, 1),
                    clamp(c.getInt("frostbites.exposure-seconds", DEFAULTS.frostbiteSeconds), 1, 600),
                    clamp(c.getInt("frostbites.max-nearby", DEFAULTS.frostbiteMaxNearby), 0, 256));
        }

        private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
        private static double clamp(double v, double min, double max) {
            return Double.isNaN(v) ? min : Math.max(min, Math.min(max, v));
        }
    }
}
