package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * What players feel inside a permanent blizzard zone (1.32.0), every {@value #PERIOD_TICKS} ticks on the server thread:
 * dense flakes, the wind pushing players outside, poor sight, the howling wind; once a second the extra snow build-up
 * and, for admins nearby, particles along the zone's edge. The cold (and freeze damage) is part of the cold loop.
 */
public final class BlizzardEffects {
    public static final int PERIOD_TICKS = 10;
    /** Admins see the edge of zones whose border is closer than this. */
    static final int EDGE_RANGE = 48;
    private static final Particle.DustOptions EDGE = new Particle.DustOptions(Color.fromRGB(120, 200, 255), 1.6f);

    private final WinterPlugin plugin;
    private int runs;

    public BlizzardEffects(WinterPlugin plugin) { this.plugin = plugin; }

    /** Horizontal unit vector the wind blows TO, from the compass degree it comes FROM (0 = north, 90 = east). */
    public static Vector windTo(double fromDegrees) {
        double to = Math.toRadians(fromDegrees + 180);
        return new Vector(Math.sin(to), 0, -Math.cos(to));
    }

    /**
     * Points of a zone's edge circle for an admin standing at x/z: spaced about 1.5 blocks, only those within
     * {@code reach} blocks of him, at most {@code max}. Empty when he is farther than {@link #EDGE_RANGE} from the edge.
     */
    public static List<double[]> edgePoints(BlizzardZones.Zone zone, double x, double z, double reach, int max) {
        double distance = Math.hypot(x - zone.x(), z - zone.z());
        if (Math.abs(distance - zone.radius()) > EDGE_RANGE) return List.of();
        int steps = Math.max(8, (int) Math.ceil(2 * Math.PI * zone.radius() / 1.5));
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < steps && out.size() < max; i++) {
            double a = 2 * Math.PI * i / steps;
            double px = zone.x() + 0.5 + Math.cos(a) * zone.radius(), pz = zone.z() + 0.5 + Math.sin(a) * zone.radius();
            if (Math.hypot(px - x, pz - z) <= reach) out.add(new double[]{px, pz});
        }
        return out;
    }

    public void tick() {
        BlizzardZones zones = plugin.blizzards();
        if (zones == null || zones.zones().isEmpty() || plugin.faulted()) return;
        runs++;
        boolean second = runs % (20 / PERIOD_TICKS) == 0, sound = runs % 4 == 0;
        Vector wind = windTo(plugin.settings().windBlown().from());
        boolean thaw = plugin.state() != null && plugin.state().data().thaw;
        // Folia: each player's flakes, wind and darkness on his own thread (at once on Paper)
        for (Player player : Bukkit.getOnlinePlayers()) at.vystorm.winter.PlayerThreads.run(plugin, player, () -> {
            Location at = player.getLocation();
            World world = player.getWorld();
            if (second && player.hasPermission("winter.admin") && plugin.runtimeConfig().getBoolean("blizzard-zones.show-edges", true)) showEdges(player, zones);
            if (thaw || !plugin.settings().includes(world)) return;
            var found = zones.at(world.getUID(), at.getX(), at.getY(), at.getZ());
            if (found.isEmpty()) return;
            BlizzardZones.Strength strength = found.get().getValue().strength();
            boolean outside = WinterCold.exposure(player, plugin.cold()) == ColdModel.Exposure.OUTSIDE;
            boolean flakes = plugin.snowfall() == null || !plugin.snowfall().optedOut(player);
            if (flakes && strength.density() > 0) {
                Location around = at.clone().add(0, 1.5, 0);
                int count = strength.flakesPerRun(PERIOD_TICKS);
                // Wind makes the flakes fly sideways: a stronger speed with more wind.
                player.spawnParticle(Particle.SNOWFLAKE, around, count, 5, 3, 5, 0.05 + 0.4 * strength.wind());
                player.spawnParticle(Particle.WHITE_ASH, around, count / 2, 4, 2, 4, 0.02);
            }
            if (outside && strength.eyeFlakes() > 0 && flakes)
                player.spawnParticle(Particle.SNOWFLAKE, player.getEyeLocation().add(player.getLocation().getDirection().multiply(1.2)),
                        strength.eyeFlakes(), 0.9, 0.6, 0.9, 0.02);
            boolean exposedPlayer = outside && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
            if (exposedPlayer && strength.push() > 0 && !player.isFlying() && player.getVehicle() == null)
                player.setVelocity(player.getVelocity().add(wind.clone().multiply(strength.push())));
            if (exposedPlayer && strength.darkens()) {
                PotionEffect current = player.getPotionEffect(PotionEffectType.DARKNESS);
                if (current == null || current.getDuration() < 30)
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 80, 0, true, false, false));
            }
            if (sound && outside && strength.sound() > 0)
                player.playSound(at, "minecraft:item.elytra.flying", (float) strength.sound(), 0.6f);
        });
        // the build-up feeds the snow engine, which is off on Folia
        if (second && !thaw && plugin.terrain() != null && !plugin.regionThreaded()) for (BlizzardZones.Zone zone : zones.zones().values()) {
            if (zone.strength().buildup() <= 0) continue;
            World world = Bukkit.getWorld(zone.world());
            if (world == null || !plugin.settings().includes(world) || !world.isChunkLoaded(zone.x() >> 4, zone.z() >> 4)) continue;
            plugin.terrain().boost(zone, zone.strength().buildup());
        }
    }

    private void showEdges(Player player, BlizzardZones zones) {
        Location at = player.getLocation();
        UUID world = player.getWorld().getUID();
        for (BlizzardZones.Zone zone : zones.zones().values()) {
            if (!zone.world().equals(world)) continue;
            double y = Math.clamp(at.getY() + 1, zone.minY(), zone.maxY() + 1);
            for (double[] p : edgePoints(zone, at.getX(), at.getZ(), 40, 96))
                player.spawnParticle(Particle.DUST, p[0], y, p[1], 2, 0.1, 0.6, 0.1, 0, EDGE);
        }
    }
}
