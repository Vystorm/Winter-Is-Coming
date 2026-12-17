package at.vystorm.winter;

import at.vystorm.winter.menu.*;


import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/**
 * The {@code /winter} command tree for Vystorm Core: names, aliases, usage, permissions, argument suggestions and the
 * handler each branch calls on {@link WinterPlugin}. Server thread only.
 */
final class WinterCommandTree {
    private WinterCommandTree() {}

    /**
     * {@code /winter} as a Vystorm Core command tree (Core 0.45.0): names, aliases, usage and help come from
     * {@code commands.winter.*} in the language files ({@code /winterzeit kalender}, {@code /冬季 雪球}); English always
     * works, also from the console and for the acceptance harness. Without arguments it shows the status. {@code p} may be
     * a mock or {@code null} in tests that only look at names and help.
     */
    static Vystorm.vystorm_core.commands.CommandSpec commandSpec(WinterPlugin p) {
        // Subcommands of switched-off features are left out of tab completion and help. Core asks the condition at every
        // completion, so a switch changed with /winter reload applies at once; the command still answers the off message.
        // Each node is gated on its OWN switch only: Core does not run a hidden node at all, so duel, surrender and sled
        // stay listed when only snowball fights or sledding are off, and then answer which switch they need.
        return Vystorm.vystorm_core.commands.CommandSpec.command("winter").aliases("vwinter")
                .executes(ctx -> p.commandRoot(ctx.sender()))
                .sub("status", s -> s.executes(ctx -> p.commandStatus(ctx.sender()))
                        .sub("damaged", l -> l.permission("winter.admin").executes(ctx -> p.commands().damagedChunks(ctx.sender()))))
                .sub("missions", s -> hide(p, s, sw -> sw.on("community-missions.enabled")).permission("winter.missions").playerOnly().executes(ctx -> p.commandMissions(ctx.player())))
                .sub("warmth", s -> hide(p, s, sw -> sw.on("cold.enabled")).playerOnly().executes(ctx -> p.commandWarmth(ctx.player())))
                .sub("preview", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS)).permission("winter.admin").arg(dateArg(p)).executes(ctx -> p.commandPreview(ctx.sender(), ctx.get("date"))))
                .sub("setdate", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS)).permission("winter.admin").arg(dateArg(p)).executes(ctx -> p.commandSetDate(ctx.sender(), ctx.get("date"))))
                .sub("resume", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS) || p.hasOverride()).permission("winter.admin").executes(ctx -> p.commandResume(ctx.sender())))
                .sub("thaw", s -> s.permission("winter.admin").executes(ctx -> p.commandThaw(ctx.sender())))
                .sub("admin", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.ADMIN_MENU)).permission("winter.admin").playerOnly().executes(ctx -> p.commandAdmin(ctx.player())))
                .sub("lamp", s -> hide(p, s, sw -> sw.on("lamps.enabled")).permission("winter.admin").playerOnly().executes(ctx -> p.commands().guarded(ctx.sender(), () -> p.lamps.toggle(ctx.player())))
                        .sub("add", l -> l.executes(ctx -> p.commands().guarded(ctx.sender(), () -> p.lamps.select(ctx.player(), true))))
                        .sub("remove", l -> l.executes(ctx -> p.commands().guarded(ctx.sender(), () -> p.lamps.select(ctx.player(), false)))))
                .sub("reload", s -> s.permission("winter.admin").executes(ctx -> p.commandReload(ctx.sender())))
                .sub("claim", s -> s.playerOnly().visibleWhen(sender -> sender.hasPermission("winter.claim")).executes(ctx -> p.claim(ctx.sender())))
                .sub("claims", s -> s.visibleWhen(sender -> sender.hasPermission(sender instanceof Player ? "winter.claim" : "winter.admin")).executes(ctx -> p.commandClaims(ctx.sender())))
                .sub("calendar", s -> hide(p, s, sw -> sw.on("advent-calendar.enabled")).permission(CalendarMenu.PERMISSION).playerOnly().executes(ctx -> p.commandCalendar(ctx.player())))
                .sub("snowball", s -> hide(p, s, sw -> sw.on("snowball-fight.enabled")).permission(SnowballFight.PERMISSION).playerOnly().executes(ctx -> p.commandSnowball(ctx.player()))
                        .sub("invites", l -> l.executes(ctx -> p.snowball.invitations(ctx.player()))))
                .sub("duel", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DUELS)).permission(SnowballFight.PERMISSION).playerOnly()
                        .arg(Vystorm.vystorm_core.commands.Arg.word("player").suggests((ctx, prefix) -> {
                            Player player = ctx.player();
                            if (p == null || p.snowball == null || player == null || !p.snowball.active(player)) return List.of();
                            return Bukkit.getOnlinePlayers().stream().filter(o -> o != player && player.canSee(o) && p.snowball.active(o))
                                    .map(Player::getName).sorted().toList();
                        }))
                        .executes(ctx -> p.commandDuel(ctx.player(), ctx.get("player"))))
                .sub("surrender", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DUELS)).permission(SnowballFight.PERMISSION).playerOnly().executes(ctx -> p.commandSurrender(ctx.player())))
                .sub("storm", s -> hide(p, s, sw -> sw.on("storms.enabled")).executes(ctx -> p.commandStorm(ctx.sender(), null))
                        .sub("effects", l -> l.playerOnly().permission("winter.snowfall").executes(ctx ->
                                p.lang.send(ctx.player(), p.snowfall.toggle(ctx.player()) ? "storm-effects-full" : "storm-effects-reduced")))
                        .sub("pause", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.integer("minutes", 1, 1440))
                                .arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commands().pauseWeather(ctx.sender(), ctx.get("minutes"), ctx.getOr("world", null))))
                        .sub("snowstorm", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "snowstorm", ctx.getOr("world", null))))
                        .sub("blizzard", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "blizzard", ctx.getOr("world", null))))
                        .sub("stop", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "stop", ctx.getOr("world", null)))))
                .sub("build", s -> hide(p, s, sw -> sw.on("build-mode.enabled")).permission("winter.build").playerOnly().executes(ctx -> p.commandBuild(ctx.player())))
                .sub("snowfall", s -> hide(p, s, sw -> sw.on("snowfall.enabled")).permission("winter.snowfall").playerOnly().executes(ctx -> p.commandSnowfall(ctx.player())))
                .sub("spot", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.SPOTS)).permission("winter.admin").executes(ctx -> p.commandSpot(ctx.sender(), "list", null, null))
                        .sub("list", l -> l.executes(ctx -> p.commandSpot(ctx.sender(), "list", null, null)))
                        .sub("add", l -> l.playerOnly().arg(spotArg(p)).arg(Vystorm.vystorm_core.commands.Arg.integer("radius", 8, 2000).suggests((ctx, prefix) -> List.of("8", "64", "2000")).optional())
                                .executes(ctx -> p.commandSpot(ctx.sender(), "add", ctx.get("spot"), ctx.<Integer>getOr("radius", null))))
                        .sub("remove", l -> l.arg(spotArg(p)).executes(ctx -> p.commandSpot(ctx.sender(), "remove", ctx.get("spot"), null))))
                .sub("season", s -> s.permission("winter.admin").executes(ctx -> p.commandSeason(ctx.sender(), null, null, null, null))
                        .sub("menu", l -> l.playerOnly().executes(ctx -> p.commandSeason(ctx.sender(), "menu", null, null, null)))
                        .sub("world", l -> l.arg(worldArg()).arg(seasonKeyArg()).arg(seasonValueArg())
                                .executes(ctx -> p.commandSeason(ctx.sender(), "world", ctx.get("world"), ctx.get("key"), ctx.get("value"))))
                        .sub("spot", l -> l.arg(spotArg(p)).arg(seasonKeyArg()).arg(seasonValueArg())
                                .executes(ctx -> p.commandSeason(ctx.sender(), "spot", ctx.get("spot"), ctx.get("key"), ctx.get("value")))))
                .sub("blizzard", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.BLIZZARD_ZONES)).permission("winter.admin")
                        .executes(ctx -> p.commandBlizzard(ctx.sender(), "list", null, null, null))
                        .sub("list", l -> l.executes(ctx -> p.commandBlizzard(ctx.sender(), "list", null, null, null)))
                        .sub("menu", l -> l.playerOnly().executes(ctx -> p.commandBlizzard(ctx.sender(), "menu", null, null, null)))
                        .sub("add", l -> l.playerOnly().arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.integer("radius", 4, 500).suggests((ctx, prefix) -> List.of("16", "32", "64")).optional())
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "add", ctx.get("zone"), ctx.<Integer>getOr("radius", null) == null ? null : String.valueOf(ctx.<Integer>getOr("radius", null)), null)))
                        .sub("remove", l -> l.arg(blizzardArg(p)).executes(ctx -> p.commandBlizzard(ctx.sender(), "remove", ctx.get("zone"), null, null)))
                        .sub("set", l -> l.arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.word("key").suggests((ctx, prefix) ->
                                        Arrays.stream(at.vystorm.winter.world.BlizzardZones.Key.values()).map(at.vystorm.winter.world.BlizzardZones.Key::path).toList()))
                                .arg(Vystorm.vystorm_core.commands.Arg.word("value").suggests((ctx, prefix) -> List.of("0", "0.5", "1", "100", "true", "false")))
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "set", ctx.get("zone"), ctx.get("key"), ctx.get("value"))))
                        .sub("preset", l -> l.arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.word("preset").suggests((ctx, prefix) -> List.of("light", "strong", "extreme")))
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "preset", ctx.get("zone"), ctx.get("preset"), null))))
                .sub("sled", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.SLED_RUNS)).permission("winter.sled").executes(ctx -> p.commandSled(ctx.sender(), "list", null))
                        .sub("list", l -> l.executes(ctx -> p.commandSled(ctx.sender(), "list", null)))
                        .sub("top", l -> l.arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "top", ctx.get("run"))))
                        .sub("create", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "create", ctx.get("run"))))
                        .sub("finish", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "finish", ctx.get("run"))))
                        .sub("delete", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "delete", ctx.get("run")))))
                .build();
    }

    /**
     * Lists a subcommand only while its feature is on, read from the CURRENT switches at every completion (reload
     * replaces them); it still runs and answers the shared off message. Without a plugin (tests) the node is unchanged.
     */
    private static Vystorm.vystorm_core.commands.CommandSpec.Builder hide(WinterPlugin p, Vystorm.vystorm_core.commands.CommandSpec.Builder sub,
                                                                          java.util.function.Predicate<WinterSwitches> on) {
        if (p == null) return sub;
        return sub.visibleWhen(() -> on.test(p.switches() == null ? WinterSwitches.DEFAULTS : p.switches()));
    }

    /** After a reload: sends players their command list again when a switch changed (Core 0.65.0). */
    static void switchesReloaded(Vystorm.vystorm_core.commands.CoreCommandsInterface commands, WinterSwitches before, WinterSwitches after) {
        if (commands != null && !java.util.Objects.equals(before, after)) commands.refresh();
    }

    private static Vystorm.vystorm_core.commands.Arg<String> spotArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("spot").suggests((ctx, prefix) ->
                p == null || p.zones == null ? List.of() : List.copyOf(p.zones.spots().keySet()));
    }

    private static Vystorm.vystorm_core.commands.Arg<String> blizzardArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("zone").suggests((ctx, prefix) ->
                p == null || p.blizzards == null ? List.of() : List.copyOf(p.blizzards.zones().keySet()));
    }

    private static Vystorm.vystorm_core.commands.Arg<String> worldArg() {
        return Vystorm.vystorm_core.commands.Arg.word("world").suggests((ctx, prefix) -> Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == World.Environment.NORMAL).map(World::getName).toList());
    }

    private static Vystorm.vystorm_core.commands.Arg<String> seasonKeyArg() {
        return Vystorm.vystorm_core.commands.Arg.word("key").suggests((ctx, prefix) ->
                Arrays.stream(at.vystorm.winter.season.SeasonRules.Key.values()).map(at.vystorm.winter.season.SeasonRules.Key::path).toList());
    }

    private static Vystorm.vystorm_core.commands.Arg<String> seasonValueArg() {
        return Vystorm.vystorm_core.commands.Arg.word("value").suggests((ctx, prefix) -> List.of("inherit", "true", "false", "cycle", "spring",
                "summer", "autumn", "winter", "real", "monthly", "weekly", "0", "1", "7", "0.5"));
    }

    private static Vystorm.vystorm_core.commands.Arg<String> sledArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("run").suggests((ctx, prefix) -> p == null || p.sledRuns == null ? List.of() : List.copyOf(p.sledRuns.names()));
    }

    private static Vystorm.vystorm_core.commands.Arg<String> dateArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("date").suggests((ctx, prefix) -> p == null ? List.of() : p.dateOptions(prefix));
    }
}
