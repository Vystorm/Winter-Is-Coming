package at.vystorm.winter.world;

import static at.vystorm.winter.WinterFlags.Key.STORMS;

import at.vystorm.winter.WinterPlugin;
import java.util.*;
import org.bukkit.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Winter weather events: now and then a world under winter control gets a snowstorm or a blizzard. Players are warned
 * a few minutes before; during the storm it snows, players outside get colder faster, see dense snow and (blizzard)
 * pulsing darkness, and the action bar tells them to find shelter. Planned storm times survive restarts. Runs every second on the server thread.
 */
public final class WinterStorms {
    public enum Kind { SNOWSTORM, BLIZZARD; public String key() { return name().toLowerCase(Locale.ROOT); } }

    public record Options(boolean enabled, int minGapMinutes, int maxGapMinutes, int warningMinutes, int durationMinutes,
                          double blizzardChance, double snowstormCold, double blizzardCold, boolean darkness) {
        public static Options read(FileConfiguration c) {
            int min = Math.clamp(c.getInt("storms.min-gap-minutes", 60), 5, 1440);
            int max = Math.clamp(c.getInt("storms.max-gap-minutes", 150), min, 2880);
            return new Options(c.getBoolean("storms.enabled", true), min, max, Math.clamp(c.getInt("storms.warning-minutes", 2), 0, 30),
                    Math.clamp(c.getInt("storms.duration-minutes", 6), 1, 60), Math.clamp(c.getDouble("storms.blizzard-chance", 0.35), 0, 1),
                    Math.clamp(c.getDouble("storms.snowstorm-cold", 1.6), 1, 5), Math.clamp(c.getDouble("storms.blizzard-cold", 2.5), 1, 5),
                    c.getBoolean("storms.darkness", true));
        }
    }

    /** One planned or running storm; times in epoch millis. */
    public record Storm(Kind kind, long warnAt, long start, long end) {
        boolean running(long now) { return now >= start && now < end; }
    }

    /**
     * Plans the next storm after {@code now}: the gap is drawn between the two limits and stretched when the winter is
     * weak ({@code intensity} below 1); null when there is no winter.
     */
    public static Storm plan(long now, Options o, double intensity, Random random) {
        if (!o.enabled() || intensity <= 0) return null;
        double minutes = o.minGapMinutes() + random.nextDouble() * (o.maxGapMinutes() - o.minGapMinutes());
        minutes /= Math.clamp(intensity, 0.25, 1);
        long start = now + Math.round(minutes * 60_000);
        Kind kind = random.nextDouble() < o.blizzardChance() * Math.clamp(intensity, 0, 1) ? Kind.BLIZZARD : Kind.SNOWSTORM;
        return new Storm(kind, start - o.warningMinutes() * 60_000L, start, start + o.durationMinutes() * 60_000L);
    }

    /** Cold multiplier for players outside. */
    public static double coldFactor(Kind kind, Options o) {
        return kind == null ? 1 : kind == Kind.BLIZZARD ? o.blizzardCold() : o.snowstormCold();
    }

    private final WinterPlugin plugin;
    private final Random random = new Random();
    // Folia (1.36.0): storms are read from each player's thread (cold), the visitors written there
    private final Map<UUID, Storm> storms = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> warned = java.util.concurrent.ConcurrentHashMap.newKeySet(), started = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private Options options;
    private final Set<UUID> exposed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<UUID>> visitors = new java.util.concurrent.ConcurrentHashMap<>();
    private int seconds;

    public WinterStorms(WinterPlugin plugin) { this.plugin = plugin; this.options = Options.read(plugin.runtimeConfig());
        if (plugin.state() != null) storms.putAll(plugin.state().data().forecasts);
    }

    private void schedule(UUID world, Storm storm) {
        try {
            if (plugin.state() != null) plugin.state().forecast(world, storm);
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            return;
        }
        if (storm == null) storms.remove(world); else storms.put(world, storm);
    }

    public Options options() { return options; }

    /** The storm running in {@code world} right now. */
    public Optional<Kind> active(World world) {
        Storm storm = storms.get(world.getUID());
        return storm != null && storm.running(System.currentTimeMillis()) ? Optional.of(storm.kind()) : Optional.empty();
    }

    public Optional<Storm> planned(World world) { return Optional.ofNullable(storms.get(world.getUID())); }

    public double coldFactor(Player player) {
        Kind kind = active(player.getWorld()).orElse(null);
        return kind != null && allowedAt(player) ? coldFactor(kind, options) : 1;
    }

    boolean allowedAt(Player player) {
        return plugin.flags().allowed(STORMS, null, player.getLocation(), false);
    }

    /** Admin: starts a storm now (no warning) for the configured duration. */
    public void start(World world, Kind kind) {
        long now = System.currentTimeMillis();
        schedule(world.getUID(), new Storm(kind, now, now, now + options.durationMinutes() * 60_000L));
        forgetVisitors(world.getUID());
        warned.add(world.getUID()); started.remove(world.getUID());
    }

    /** Admin: ends a running storm and plans the next one. */
    public boolean stop(World world) {
        Storm storm = storms.get(world.getUID());
        if (storm == null || !storm.running(System.currentTimeMillis())) return false;
        schedule(world.getUID(), new Storm(storm.kind(), storm.warnAt(), storm.start(), System.currentTimeMillis()));
        return true;
    }

    public void tick() {
        options = Options.read(plugin.runtimeConfig());
        seconds++;
        long now = System.currentTimeMillis();
        for (World world : Bukkit.getWorlds()) {
            UUID id = world.getUID();
            // 1.32.0: per world: its own season or the strongest winter of its spots with own settings
            boolean placed = plugin.locals() != null;
            double intensity = placed ? plugin.worldIntensity(world) : plugin.season().intensity();
            boolean winter = options.enabled() && intensity > 0 && !"THAW".equals(placed ? plugin.worldPhase(world) : plugin.season().phase());
            if (!winter || !plugin.controls(world) || world.getEnvironment() != World.Environment.NORMAL) {
                if (storms.containsKey(id)) { schedule(id, null); warned.remove(id); started.remove(id); forgetVisitors(id); }
                continue;
            }
            Storm storm = storms.get(id);
            if (storm == null || now >= storm.end()) {
                if (storm != null && started.remove(id)) tellWorld(world, "storm.ended", storm.kind());
                forgetVisitors(id);
                warned.remove(id);
                schedule(id, storm = plan(now, options, intensity, random));
                if (plugin.faulted()) return;
                if (storm == null) { storms.remove(id); continue; }
            }
            if (now >= storm.warnAt() && now < storm.start() && warned.add(id))
                tellWorld(world, "storm.warning", storm.kind(), "minutes", Math.max(1, (storm.start() - now + 59_999) / 60_000));
            if (!storm.running(now)) continue;
            started.add(id);
            effects(world, storm.kind());
        }
    }

    private void effects(World world, Kind kind) {
        List<Player> players = new ArrayList<>(world.getPlayers());
        if (!players.isEmpty()) Collections.rotate(players, (int) Math.floorMod(64L * seconds, players.size()));
        java.util.concurrent.atomic.AtomicInteger shown = new java.util.concurrent.atomic.AtomicInteger();
        // Folia (1.36.0): each player is looked at on his own thread (at once on Paper), so the visitors of the storm
        // are kept as one concurrent set: players who left the world drop out here, the others on their own thread
        Set<UUID> present = visitors.computeIfAbsent(world.getUID(), unused -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        Set<UUID> inWorld = new HashSet<>();
        for (Player player : players) inWorld.add(player.getUniqueId());
        for (UUID id : List.copyOf(present)) if (!inWorld.contains(id)) { present.remove(id); exposed.remove(id); }
        for (Player player : players) at.vystorm.winter.PlayerThreads.run(plugin, player, () -> {
            UUID id = player.getUniqueId();
            if (!plugin.winterAt(player)   // spots limit storms too (1.24.1)
                    || plugin.settings().excludedBiomes().contains(BiomeKeys.key(player.getLocation().getBlock().getBiome()))
                    || !allowedAt(player)) {
                if (present.remove(id)) exposed.remove(id);
                return;
            }
            if (present.add(id)) {
                Storm running = storms.get(world.getUID());
                long millis = running == null ? 0 : running.end() - System.currentTimeMillis();
                // The storm shows itself (snow, wind, darkness); a gust and an action bar line instead of chat.
                cue(player, "minecraft:item.elytra.flying", 0.5f, 0.4f);
                notice(player, "storm.started", "kind", plugin.lang().plain(player, "storm.kind." + kind.key()),
                        "minutes", Math.max(1, (millis + 59_999) / 60_000));
            }
            if ((player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.ADVENTURE)
                    || WinterCold.exposure(player, plugin.cold()) != ColdModel.Exposure.OUTSIDE) {
                exposed.remove(id);
                return;
            }
            if (exposed.add(id)) plugin.lang().actionBar(player, "storm.shelter", "kind", plugin.lang().plain(player, "storm.kind." + kind.key()));
            if (plugin.snowfall() != null && plugin.snowfall().optedOut(player)) return;
            if (shown.getAndIncrement() < 64) {
                Location at = player.getLocation().add(0, 1.5, 0);
                int count = kind == Kind.BLIZZARD ? 90 : 40;
                player.spawnParticle(Particle.SNOWFLAKE, at, count, 4, 2.5, 4, 0.12);
                player.spawnParticle(Particle.WHITE_ASH, at, count / 2, 3, 2, 3, 0.02);
            }
            if (kind == Kind.BLIZZARD && options.darkness()) {
                PotionEffect current = player.getPotionEffect(PotionEffectType.DARKNESS);
                if (current == null || current.getDuration() < 30)
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 80, 0, true, false, false));
            }
        });
    }

    public void announceEnd(World world, Kind kind) { tellWorld(world, "storm.ended", kind); }

    private void tellWorld(World world, String key, Kind kind, Object... more) {
        for (Player player : world.getPlayers()) at.vystorm.winter.PlayerThreads.run(plugin, player, () -> {
            if (!plugin.winterAt(player) || !allowedAt(player)) return;
            Object[] args = new Object[more.length + 2];
            args[0] = "kind"; args[1] = plugin.lang().plain(player, "storm.kind." + kind.key());
            System.arraycopy(more, 0, args, 2, more.length);
            notice(player, key, args);
            if (key.equals("storm.warning")) cue(player, "minecraft:item.elytra.flying", 0.25f, 0.5f);
            else cue(player, "minecraft:weather.rain.above", 0.3f, 1.2f);
        });
    }

    /** Action bar line; the old chat line only with {@code event-chat.enabled: true}. */
    private void notice(Player player, String key, Object... args) {
        if (plugin.eventChat()) plugin.lang().send(player, key, args);
        else plugin.lang().actionBar(player, key, args);
    }

    private static void cue(Player player, String sound, float volume, float pitch) {
        try { player.playSound(player.getLocation(), sound, volume, pitch); }
        catch (RuntimeException | LinkageError noSound) { /* cue is optional */ }
    }

    private void forgetVisitors(UUID world) {
        Set<UUID> previous = visitors.remove(world);
        if (previous != null) exposed.removeAll(previous);
    }
    public void close() { storms.clear(); warned.clear(); started.clear(); visitors.clear(); exposed.clear(); }
}
