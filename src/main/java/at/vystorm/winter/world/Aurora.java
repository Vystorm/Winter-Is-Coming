package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSwitches;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Northern lights (wave 3 wish): on some clear winter nights ({@code aurora.chance}, default 0.2 of the nights, the
 * same for everyone in a world) a green to violet curtain of light waves over the northern sky. Only particles, sent to
 * each player under the open sky; nothing in the world changes and nothing is written to chat.
 */
public final class Aurora {
    /** Ticks between two waves of particles. */
    public static final int PERIOD_TICKS = 10;
    /** Clients only draw normal particles within 32 blocks; every point stays inside. */
    static final double MAX_DISTANCE = 31.5;
    static final double RADIUS = 20, HEIGHT = 16;
    static final int COLUMNS = 36, ROWS = 4;
    private static final Color[] COLORS = {Color.fromRGB(70, 255, 150), Color.fromRGB(60, 235, 190), Color.fromRGB(90, 180, 255), Color.fromRGB(170, 100, 255)};

    private final WinterPlugin plugin;
    private long ticks;

    public Aurora(WinterPlugin plugin) { this.plugin = plugin; }

    /** Runs every {@link #PERIOD_TICKS} ticks. */
    public void tick() {
        if (!plugin.switches().on(WinterSwitches.Feature.AURORA)) return;
        ticks += PERIOD_TICKS;
        double chance = Math.clamp(plugin.runtimeConfig().getDouble("aurora.chance", 0.2), 0, 1);
        double time = ticks / 20.0;
        // Folia: each player's sky on his own thread (at once on Paper)
        for (Player player : Bukkit.getOnlinePlayers()) at.vystorm.winter.PlayerThreads.run(plugin, player, () -> {
            World world = player.getWorld();
            if (!plugin.controls(world) || world.hasStorm() || !night(world.getTime())) return;
            if (!auroraNight(world.getUID(), world.getFullTime() / 24000L, chance)) return;
            Location eye = player.getEyeLocation();
            if (eye.getBlock().getLightFromSky() < 15 || !plugin.winterAt(player)) return;
            for (Point p : curtain(time)) {
                player.spawnParticle(Particle.DUST, eye.getX() + p.dx(), eye.getY() + p.dy(), eye.getZ() + p.dz(), 1, 0.4, 0.3, 0.4, 0,
                        new Particle.DustOptions(COLORS[p.row()], 3.5f));
            }
        });
    }

    /** Night sky: from dusk to dawn (13000..23000). */
    static boolean night(long time) {
        long t = Math.floorMod(time, 24000L);
        return t >= 13000 && t <= 23000;
    }

    /** Stable per world and day: everybody in the world sees the same aurora night, also after a restart. */
    static boolean auroraNight(UUID world, long day, double chance) {
        if (chance <= 0) return false;
        if (chance >= 1) return true;
        long bits = world.getMostSignificantBits() ^ world.getLeastSignificantBits() ^ (day * 0x9E3779B97F4A7C15L);
        bits ^= bits >>> 33;
        bits *= 0xff51afd7ed558ccdL;
        bits ^= bits >>> 33;
        bits *= 0xc4ceb9fe1a85ec53L;
        bits ^= bits >>> 33;
        return (bits >>> 11) / (double) (1L << 53) < chance;
    }

    record Point(double dx, double dy, double dz, int row) {}

    /** The curtain at time {@code seconds}: an arc over the northern sky (negative z), waving slowly. */
    static List<Point> curtain(double seconds) {
        List<Point> points = new ArrayList<>(COLUMNS * ROWS);
        for (int c = 0; c < COLUMNS; c++) {
            double angle = Math.toRadians(-70 + 140.0 * c / (COLUMNS - 1));
            double sway = Math.sin(angle * 3 + seconds * 0.6) * 2.5 + Math.sin(angle * 7 - seconds * 1.1);
            double r = RADIUS + sway * 0.4;
            double dx = Math.sin(angle) * r, dz = -Math.cos(angle) * r;
            double base = HEIGHT + Math.sin(angle * 2 + seconds * 0.4) * 2;
            for (int row = 0; row < ROWS; row++) {
                double dy = base + row * 1.6;
                double scale = Math.min(1, MAX_DISTANCE / Math.sqrt(dx * dx + dy * dy + dz * dz));
                points.add(new Point(dx * scale, dy * scale, dz * scale, row));
            }
        }
        return points;
    }
}
