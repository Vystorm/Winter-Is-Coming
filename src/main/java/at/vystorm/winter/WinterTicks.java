package at.vystorm.winter;

import at.vystorm.winter.season.SeasonClock;

import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.season.HolidayRules;
import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/** The plugin's timers (snow and ice cycle, cold, frostbites, building halos, aurora, the one-second season refresh, snowfall, saves, lamps) and the season refresh and holiday celebration they drive. Server thread only. */
final class WinterTicks {
    private final WinterPlugin p;

    WinterTicks(WinterPlugin p) { this.p = p; }

    void startTasks() {
        p.tasks.timer(1, 1, () -> {
            if (!p.failed && !p.regionThreaded) p.terrain.cycle();
            // Permanent blizzard zones (1.32.0) on the same timer, every PERIOD_TICKS ticks
            if (!p.failed && p.blizzardEffects != null && ++p.blizzardTicks % at.vystorm.winter.world.BlizzardEffects.PERIOD_TICKS == 0
                    && p.on(WinterSwitches.Feature.BLIZZARD_ZONES)) p.blizzardEffects.tick();
        });
        if (p.coldLoop != null) p.tasks.timer(5, 10, () -> p.coldLoop.tick());
        // Frostbites (1.34.0) only where the server has them (Minecraft 26.4 and newer); no timer at all before.
        if (p.frostbites != null && at.vystorm.winter.world.Frostbites.available())
            p.tasks.timer(11, at.vystorm.winter.world.Frostbites.PERIOD_TICKS, () -> { if (!p.failed) p.frostbites.tick(); });
        if (p.building != null) p.tasks.timer(3, 20, p::tickBuilding);
        if (p.aurora != null) p.tasks.timer(13, at.vystorm.winter.world.Aurora.PERIOD_TICKS, () -> { if (!p.failed) p.aurora.tick(); });
        p.tasks.timer(1, 20, () -> {
            if (!p.failed) {
                p.refresh();
                if (p.storms != null) p.storms.tick();
                if (p.weather != null) p.weather.tick();
                if (p.events != null && p.hubMode.allows("world-events") && p.seconds++%30 == 0) p.events.tick();
                celebration();
                if (p.snowball != null) p.snowball.tick();
            }
        });
        p.tasks.timer(9, at.vystorm.winter.world.Snowfall.PERIOD_TICKS, () -> {
            // Folia: each player's flakes on his own thread (at once on Paper)
            if (!p.failed) for (Player player : Bukkit.getOnlinePlayers()) PlayerThreads.run(p, player, () -> p.snowfall.tick(List.of(player)));
        });
        if (p.snowball != null) p.tasks.timer(600, 600, () -> p.snowball.save());
        if (p.legacyJournal != null) p.tasks.timer(1200, 1200, p.legacyJournal::saveLater);
        if (p.lamps != null) p.tasks.timer(7, p.lamps.periodTicks(), () -> {
            if (!p.failed) p.lamps.tick();
        });
    }

    public void refresh() {
        LocalDate date = p.date();
        var next = p.settings.calendar().at(date);
        var clock = p.clock();
        if (clock.enabled() && clock.mode() != SeasonClock.Mode.REAL) {
            var now = clock.at(date, false);
            var run = now.season() == SeasonClock.Season.WINTER ? p.settings.calendar().at(p.settings.calendar().winterDate(now.progress())) : new SeasonCalendar.State(0, "OFF", 0, null, 0);
            next = new SeasonCalendar.State(run.intensity(), run.phase(), next.seasonYear(), next.holiday(), next.adventWeek());
        }
        if (p.state.data().thaw) next = new SeasonCalendar.State(0, "THAW", next.seasonYear(), next.holiday(), next.adventWeek());
        p.season = next;
        p.holiday = p.holidayFor(date, next);
        if (p.locals != null) p.locals.day(date);
        p.revision++;
        Set<UUID> ids = new HashSet<>();
        for (World world : Bukkit.getWorlds()) if (p.controls(world)) ids.add(world.getUID());
        p.activeWorlds = Set.copyOf(ids);
    }

    String holidayFor(LocalDate date, SeasonCalendar.State s) {
        MonthDay md = MonthDay.from(date);
        boolean range = p.settings.christmasStart().compareTo(p.settings.christmasEnd()) <= 0
                ? md.compareTo(p.settings.christmasStart()) >= 0 && md.compareTo(p.settings.christmasEnd()) <= 0
                : md.compareTo(p.settings.christmasStart()) >= 0 || md.compareTo(p.settings.christmasEnd()) <= 0;
        if (p.settings.christmas() && range) return "CHRISTMAS";
        if (p.settings.newYear() && s.holiday().equals("NEW_YEAR")) return "NEW_YEAR";
        if (p.settings.advent() && s.holiday().equals("ADVENT")) return "ADVENT";
        return "NONE";
    }

    /**
     * One id per server process, the same after a plugin reload in that process: a chunk record marked by another
     * run was read back from the saved world.
     */
    static UUID session() {
        return UUID.fromString((String)System.getProperties().computeIfAbsent("vystorm.winter.session", unused -> UUID.randomUUID().toString()));
    }

    /** The chat countdown runs in the last ten seconds of December, unless {@code holidays.countdown.enabled} is false. */
    static boolean countdownShown(long remaining, int month, boolean switchOn) {
        return switchOn && remaining >= 1 && remaining <= 10 && month == 12;
    }

    private void celebration() {
        ZonedDateTime now = ZonedDateTime.now(p.settings.zone());
        ZonedDateTime previous = p.previousClock;
        p.previousClock = now;
        if (previous == null || p.state.data().manualDate != null || !p.settings.newYear()) return;
        ZonedDateTime midnight = LocalDate.of(now.getYear() + (now.getMonthValue() == 12 ? 1 : 0), 1, 1).atStartOfDay(p.settings.zone());
        long remaining = Duration.between(now.withNano(0), midnight).getSeconds();
        if (countdownShown(remaining, now.getMonthValue(), p.on(WinterSwitches.Feature.COUNTDOWN)))
            for (Player player : Bukkit.getOnlinePlayers()) if (p.settings.includes(player.getWorld()))
                PlayerThreads.run(p, player, () -> p.lang.actionBar(player, "countdown", "seconds", remaining));
        boolean celebrate = false;
        if (HolidayRules.crossedNewYear(previous, now)) {
            try {
                celebrate = p.state.celebrate(now.getYear());
            } catch (RuntimeException failure) {
                p.storageFailure(failure);
                return;
            }
        }
        if (celebrate) {
            for (Player player : Bukkit.getOnlinePlayers()) if (p.settings.includes(player.getWorld())) PlayerThreads.run(p, player, () -> {
                // Fireworks and a sound are the cue; the chat line only with event-chat.enabled.
                if (p.eventChat()) p.lang.send(player, "new-year"); else p.lang.actionBar(player, "new-year");
                try { player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8F, 1.0F); } catch (RuntimeException | LinkageError noSound) { /* optional cue */ }
            });
            if (p.settings.fireworks()) for (World world : Bukkit.getWorlds()) if (p.settings.includes(world)) {
                Location at = world.getSpawnLocation().add(0, 12, 0);
                // Folia: the spawn area's own thread draws them (at once on Paper)
                Runnable show = () -> {
                    if (world.isChunkLoaded(at.getBlockX()>>4, at.getBlockZ()>>4)) {
                        world.spawnParticle(Particle.FIREWORK, at, 160, 6, 5, 6, 0.12);
                        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 2, 1);
                    }
                };
                if (p.tasks == null || !p.regionThreaded) show.run(); else p.tasks.region(at, show);
            }
        }
    }
}
