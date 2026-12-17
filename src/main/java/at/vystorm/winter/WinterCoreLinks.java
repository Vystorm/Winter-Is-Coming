package at.vystorm.winter;


import Vystorm.vystorm_core.CoreApi;
import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/** What Winter registers with Vystorm Core besides commands: switch names and descriptions, placeholders and the snowball rankings. Server thread only. Internal, not API. */
public final class WinterCoreLinks {
    private final WinterPlugin p;

    WinterCoreLinks(WinterPlugin p) { this.p = p; }

    /**
     * Gives every switch a readable name and a one-line description in the admin's language for
     * {@code /vadmin features} and declares the older booleans with other names as features, so their keys keep
     * working unchanged.
     */
    void describeSwitches() {
        WinterBootstrap owner = p.owner;
        try {
            var config = p.core.settings().config();
            for (String path : WinterSwitches.allPaths()) {
                String label = p.lang.ref(WinterSwitches.labelKey(path));
                String description = p.lang.ref(WinterSwitches.descriptionKey(path));
                if (WinterSwitches.DECLARED.contains(path)) config.feature(owner, path, label, description);
                else config.label(owner, path, label, description);
            }
            for (String path : List.of("hub-mode.enabled", "hub-mode.keep"))
                config.activation(owner, path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
            config.activation(owner, "tutorial.enabled", Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RELOAD);
        } catch (RuntimeException | LinkageError unavailable) {
            p.getLogger().fine("Feature switch descriptions unavailable: " + unavailable);
        }
    }

    /** What the {@code winter} placeholders read; every value is looked up at call time. */
    WinterPlaceholders.Source placeholderSource() {
        return new WinterPlaceholders.Source() {
            public SeasonCalendar.State season() { return p.season; }
            public String holiday() { return p.holiday; }
            public LocalDate date() { return p.state == null ? null : p.date(); }
            public Set<UUID> activeWorlds() { return p.activeWorlds; }
            public Integer daysToMilestone() {
                if (p.settings == null || p.state == null || p.failed || p.state.data().thaw) return null;
                LocalDate today = p.date();
                return p.settings.calendar().nextMilestone(today).map(m -> (int) java.time.temporal.ChronoUnit.DAYS.between(today, m.date())).orElse(null);
            }
            public boolean holidaysOn() { return p.on(WinterSwitches.Feature.HOLIDAYS); }
            public boolean coldOn() { return p.cold.enabled() && p.coldLoop != null; }
            public boolean reserveOn() { return p.reserve.enabled(); }
            public double cold(UUID id) { return p.coldLoop.level(id); }
            public double warmth(UUID id) { return p.coldLoop.reserve(id); }
            public int protection(Player player) { return p.coldLoop.protection(player); }
            public boolean snowballOn() { return p.snowballSettings.enabled() && p.snowball != null; }
            public int[] snowball(UUID id) {
                int season = p.snowball.season();
                var row = p.snowball.scores().row(id, season);
                return new int[]{row.hits(), row.wins(), p.snowball.scores().rank(id, season)};
            }
            public boolean calendarOn() { return p.calendarSettings != null && p.calendarSettings.enabled() && p.calendarStore != null; }
            public int[] calendar(UUID id) {
                LocalDate today = LocalDate.now(p.settings.zone());   // the calendar follows the real date only
                var opened = p.calendarStore.opened(id, today.getYear());
                return new int[]{opened.size(), AdventCalendar.waiting(today, opened, p.calendarSettings.catchUp())};
            }
        };
    }

    /** Duels need {@code snowball-fight.enabled} and {@code snowball-fight.duels.enabled}. */
    boolean duelsOn() {
        return (p.snowballSettings == null || p.snowballSettings.enabled()) && p.on(WinterSwitches.Feature.DUELS);
    }

    /** {@code winter:snowball-hits}: {@code rankings.enabled} and snowball fights on. */
    boolean hitsRanked() {
        return p.on(WinterSwitches.Feature.RANKINGS) && (p.snowballSettings == null || p.snowballSettings.enabled());
    }

    /** {@code winter:snowball-wins}: {@code rankings.enabled} and duels on. */
    boolean winsRanked() {
        return p.on(WinterSwitches.Feature.RANKINGS) && p.duelsOn();
    }

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    void applyRankings() {
        if (p.core == null) return;
        Throwable refused = rankings(CoreApi.has("placeholder-rankings"), p.owner, p.core::placeholders, p.hitsRanked(), p.winsRanked(),
                () -> p.snowball == null || p.season == null ? List.of() : p.snowball.scores().rows(p.snowball.season()),
                key -> p.lang == null ? key : p.lang.ref(key));
        if (refused != null && !p.rankingsRefused) {
            p.rankingsRefused = true;
            p.getLogger().warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the rankings when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean hitsOn, boolean winsOn, java.util.function.Supplier<? extends Collection<SnowballScores.Row>> rows,
                              java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            WinterRankings.apply(plugin, registry.get(), hitsOn, winsOn, rows, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }

    /**
     * Follows bulk edits (Vystorm Core 0.69.0, capability {@code blocks-edited-event}): the class that names Core's event
     * is only loaded inside this check, so an older Core changes nothing. Returns the refusal, null when it worked or
     * there was nothing to do.
     */
    public static Throwable editAware(boolean coreHasEditEvent, Runnable register) {
        if (!coreHasEditEvent) return null;
        try {
            register.run();
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }
}
