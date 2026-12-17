package at.vystorm.winter;


import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.fun.SnowballDuels;
import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

/**
 * The {@code /winter} command handlers: status, storms, sled runs, snow spots, seasons, blizzard zones, dates, thaw,
 * reload and the holiday claim. Each handler reads the plugin's state through {@link WinterPlugin}. Server thread only.
 */
final class WinterCommands {
    private final WinterPlugin p;

    WinterCommands(WinterPlugin p) { this.p = p; }

    /** {@code /winter build}: the player's snow-free area on or off (the same switch as in the Winter menu). */
    void commandBuild(Player player) {
        if (p.off(player, p.building != null && p.building.enabled())) return;
        WinterBuilding.Answer answer = p.building.toggle(player);
        p.lang.send(player, answer.key(), answer.placeholders());
    }

    /** {@code /winter snowfall}: the player switches the falling snow around himself on or off. */
    void commandSnowfall(Player player) {
        if (p.off(player, p.snowfall != null && p.snowfall.settings().enabled())) return;
        p.lang.send(player, p.snowfall.toggle(player) ? "snowfall-on" : "snowfall-off");
    }

    void commandSpot(org.bukkit.command.CommandSender sender, String action, String name, Integer radius) {
        if (!p.admin(sender) || p.off(sender, p.on(WinterSwitches.Feature.SPOTS))) return;
        try {
            switch (action) {
                case "add" -> {
                    if (!(sender instanceof Player player)) {
                        p.lang.send(sender, "sled.players-only");
                        return;
                    }
                    String key = name.toLowerCase(java.util.Locale.ROOT);
                    if (!key.matches("[a-z0-9_-]{1,32}")) {
                        p.lang.send(sender, "spot-invalid");
                        return;
                    }
                    int r = Math.max(8, Math.min(2000, radius == null ? 64 : radius));
                    var spot = new SnowZones.Spot(player.getWorld().getUID(), player.getLocation().getBlockX(), player.getLocation().getBlockZ(), r);
                    editSpot(sender, key, spot);
                }
                case "remove" -> editSpot(sender, name.toLowerCase(Locale.ROOT), null);
                default -> {
                    if (p.zones.spots().isEmpty()) {
                        p.lang.send(sender, "spot-none");
                        return;
                    }
                    p.lang.send(sender, "spot-list", "spots", String.join(", ", p.zones.spots().entrySet().stream().map(e -> e.getKey() + " (" + WinterPlugin.spotLocation(e.getValue()) + ")").toList()));
                }
            }
        } catch (RuntimeException failure) {
            p.storageFailure(failure);
        }
    }

    private void editSpot(CommandSender sender, String key, SnowZones.Spot replacement) {
        var previous = p.zones.spots().get(key);
        if (previous == null && replacement == null) {
            p.lang.send(sender, "spot-missing", "name", key);
            return;
        }
        var snapshot = Map.copyOf(p.zones.spots());
        Runnable apply = () -> {
            if (!p.admin(sender) || p.off(sender, p.on(WinterSwitches.Feature.SPOTS))) return;
            if (!snapshot.equals(p.zones.spots())) { p.lang.send(sender, "panel-unavailable"); return; }
            try {
                if (replacement == null) {
                    p.zones.remove(key);
                    p.lang.send(sender, "spot-removed", "name", key);
                } else {
                    p.zones.add(key, replacement);
                    p.lang.send(sender, "spot-added", "name", key, "radius", replacement.radius());
                }
                if (p.terrain != null) {
                    if (previous != null) p.terrain.prioritize(previous.world(), 0, 0, -1);
                    if (replacement != null) p.terrain.prioritize(replacement.world(), 0, 0, -1);
                }
            } catch (java.io.IOException failure) { p.storageFailure(failure); }
        };
        List<String> details = new ArrayList<>();
        if (previous != null) details.add(p.lang.plain(sender, replacement == null ? "spot-confirm-remove" : "spot-confirm-replace",
                "spot", key, "old", WinterPlugin.spotLocation(previous), "new", replacement == null ? "" : WinterPlugin.spotLocation(replacement)));
        if (sender instanceof Player && p.settings != null && p.getConfig().getBoolean("season-spots.only-inside", true)) {
            if (previous != null && p.settings.worlds().contains(WinterPlugin.worldName(previous.world())) && (replacement == null || !previous.world().equals(replacement.world()))
                    && snapshot.values().stream().filter(s -> s.world().equals(previous.world())).count() == 1)
                details.add(p.lang.plain(sender, "spot-last", "world", WinterPlugin.worldName(previous.world())));
            if (replacement != null && p.settings.worlds().contains(WinterPlugin.worldName(replacement.world())) && snapshot.values().stream().noneMatch(s -> s.world().equals(replacement.world())))
                details.add(p.lang.plain(sender, "spot-first", "world", WinterPlugin.worldName(replacement.world())));
        }
        if (details.isEmpty()) apply.run();
        else p.confirmAdmin(sender, String.join(" ", details), apply);
    }

    /** {@code /winter} without arguments: players get the Winter menu (1.28.0), the console the status lines. */
    void commandRoot(CommandSender sender) {
        if (sender instanceof Player player && p.playerMenu != null) guarded(player, () -> p.playerMenu.open(player));
        else p.commandStatus(sender);
    }

    void commandAdmin(Player player) {
        if (p.off(player, p.on(WinterSwitches.Feature.ADMIN_MENU))) return;
        guarded(player, () -> p.adminMenu.open(player));
    }

    /** {@code /winter season [menu | world W KEY VALUE | spot S KEY VALUE]} (1.32.0). */
    void commandSeason(CommandSender sender, String kind, String name, String key, String value) {
        if (!p.admin(sender) || p.seasonMenus == null) return;
        guarded(sender, () -> {
            if (kind == null) p.seasonMenus.here(sender);
            else if (kind.equals("menu")) { if (sender instanceof Player player) p.seasonMenus.worlds(player); }
            else p.seasonMenus.set(sender, kind, name, key, value);
        });
    }

    /** {@code /winter blizzard [list | menu | add | remove | set | preset]} (1.32.0). */
    void commandBlizzard(CommandSender sender, String action, String name, String a, String b) {
        if (!p.admin(sender) || p.seasonMenus == null) return;
        guarded(sender, () -> {
            if (action.equals("menu")) { if (sender instanceof Player player) p.seasonMenus.zones(player, 0); }
            else p.seasonMenus.blizzard(sender, action, name, a, b);
        });
    }

    /** Today and the season boundaries for the date argument (empty before startup finished). */
    List<String> dateOptions(String prefix) {
        if (p.settings == null || p.state == null) return List.of();
        return WinterPlugin.dateSuggestions(p.settings.calendar(), p.date(), prefix);
    }

    /** Runs a command action with the old error handling: bad input → "invalid", storage trouble → "faulted". */
    void guarded(CommandSender sender, Runnable action) {
        try {
            action.run();
        } catch (java.time.DateTimeException | IllegalArgumentException failure) {
            p.lang.send(sender, "invalid", "reason", failure.getMessage());
        } catch (RuntimeException failure) {
            p.storageFailure(failure);
            p.lang.send(sender, "faulted");
        }
    }

    private String label(CommandSender sender, String prefix, String value) {
        return sender instanceof Player ? p.lang.plain(sender, prefix + value.toLowerCase(Locale.ROOT)) : value;
    }

    void damagedChunks(CommandSender sender) {
        if (!p.admin(sender)) return;
        var ids = p.journal.damagedChunks().stream().map(c -> WinterPlugin.worldName(c.world()) + " (" + c.x() + ", " + c.z() + ")").sorted().toList();
        p.lang.send(sender, "damaged-list", "chunks", ids.isEmpty() ? "0" : String.join(", ", ids));
    }

    void commandStatus(CommandSender sender) {
        guarded(sender, () -> {
            p.lang.send(sender, "status", "date", p.date(), "phase", label(sender, "panel-phase-", p.season.phase()), "strength", Math.round(p.season.intensity() * 100), "holiday", label(sender, "state-", p.holiday), "blocks", p.journal.size(), "mode", label(sender, "panel-mode-", p.modeName()));
            if (p.hubMode != null && p.hubMode.enabled()) {
                if (p.hubMode.keep().isEmpty()) p.lang.send(sender, "status-hub-mode");
                else p.lang.send(sender, "status-hub-mode-keep", "features", String.join(", ", p.hubMode.keep()));
            }
            if (p.zones != null && sender instanceof Player player) {
                UUID world = player.getWorld().getUID();
                if (p.zones.limiting(world)) p.lang.send(sender, "status-spots", "count",
                        p.zones.spots().values().stream().filter(spot -> world.equals(spot.world())).count());
            } else if (p.zones != null && p.zones.limiting()) p.lang.send(sender, "status-spots", "count", p.zones.spots().size());
            if (p.building != null && p.building.enabled()) p.lang.send(sender, "status-build", "areas", p.building.areas().counted(),
                    "max", p.building.areas().settings().maxAreas(), "halos", p.building.areas().halos(), "cleared", p.building.cleared());
            if (p.terrain != null && p.terrain.limitHit() > 0) p.lang.send(sender, "status-tracking-limit", "limit", p.terrain.limitHit());
            if (p.terrain != null) {
                // 1.30.0: how far the terrain is, and what the work of the last second cost.
                if (p.terrain.timed()) {
                    long left = p.terrain.secondsLeft();
                    p.lang.send(sender, "status-terrain", "settled", p.terrain.settledChunks(), "loaded", p.terrain.loadedChunks(),
                            "left", left > 0 ? p.lang.plain(sender, "status-terrain-left", "seconds", left) : "");
                }
                double[] w = p.terrain.work();
                p.lang.send(sender, "status-terrain-work", "visits", Math.round(w[0]), "changes", Math.round(w[1]),
                        "millis", String.format(java.util.Locale.ROOT, "%.2f", w[2]), "apply", Math.round(w[3]), "write", Math.round(w[4]));
            }
            if (p.journal.legacyPending() > 0) p.lang.send(sender, "status-old-journal", "count", p.journal.legacyPending());
            if (p.snowfall != null) {
                var sf = p.snowfall.settings();
                if (sf.enabled()) p.lang.send(sender, "status-snowfall-on", "amount", sf.amount(), "radius", sf.radius());
                else p.lang.send(sender, "status-snowfall-off");
            }
            if (p.terrain != null) {
                var wind = p.settings.windBlown();
                if (p.on(WinterSwitches.Feature.WIND_BLOWN)) p.lang.send(sender, "status-wind-blown-on", "from", WinterPlugin.plainNumber(wind.from()), "angle", WinterPlugin.plainNumber(wind.angle()),
                        "rays", p.terrain.raysTraced(), "reads", p.terrain.shelterReads());
                else p.lang.send(sender, "status-wind-blown-off");
                p.lang.send(sender, "status-snow-cover", "mode", p.settings.terrain().cover() == at.vystorm.winter.world.SnowCover.Mode.SMOOTH ? "smooth" : "classic");
            }
            if (!p.failed && !p.state.data().thaw && p.season.phase().equals("OFF")) {
                LocalDate today = p.date(), next = sender instanceof Player ? p.nextWinter(today) : p.settings.calendar().nextStart(today);
                p.lang.send(sender, "next-season", "date", next, "days", java.time.temporal.ChronoUnit.DAYS.between(today, next));
            }
            if (!p.failed && !p.state.data().thaw) {
                LocalDate today = p.date();
                (sender instanceof Player ? p.milestone(today) : p.settings.calendar().nextMilestone(today)).ifPresent(m -> p.lang.send(sender, "milestone-" + m.name(), "date", m.date(),
                        "days", java.time.temporal.ChronoUnit.DAYS.between(today, m.date())));
            }
            if (sender instanceof Player player && p.coldLoop != null && p.cold.enabled() && p.coldLoop.level(player.getUniqueId()) > 0)
                p.lang.send(sender, "cold-status", "percent", Math.round(p.coldLoop.level(player.getUniqueId()) * 100));
            if (sender instanceof Player player && p.coldLoop != null && p.coldLoop.reserve(player.getUniqueId()) > 0)
                p.lang.send(sender, "warmth-status", "seconds", (int)Math.ceil(p.coldLoop.reserve(player.getUniqueId())));
        });
    }

    void commandMissions(Player player) { guarded(player, () -> p.missions.show(player)); }

    void commandWarmth(Player player) {
        guarded(player, () -> {
            if (p.failed) {
                p.lang.send(player, "faulted");
                return;
            }
            if (p.off(player, p.coldLoop != null && p.cold.enabled())) return;
            p.lang.send(player, "warmth-overview", "cold", Math.round(p.coldLoop.level(player.getUniqueId()) * 100),
                    "seconds", (int)Math.ceil(p.coldLoop.reserve(player.getUniqueId())), "protection", p.coldLoop.protection(player) * 25);
            p.lang.send(player, "warmth-tip");
        });
    }

    void commandCalendar(Player player) {
        guarded(player, () -> p.calendar.open(player));
    }

    void commandSnowball(Player player) {
        if (!p.off(player, p.snowball != null)) guarded(player, () -> p.snowball.stats(player));
    }

    // ---- winter storms ---------------------------------------------------------------------------------------------
    /** {@code /winter storm}: the storm in your world (running or next); admins start one or stop it. */
    void pauseWeather(CommandSender sender, int minutes, String name) {
        if (!p.admin(sender) || p.needs(sender, p.weather != null, "weather.enabled")) return;
        World world = name != null ? p.getServer().getWorld(name) : sender instanceof Player player ? player.getWorld() : null;
        if (world == null || !p.settings.includes(world)) { p.lang.send(sender, "storm.not-here"); return; }
        p.weather.pause(world, minutes, sender instanceof Player player ? player.getUniqueId() : null);
        p.lang.send(sender, "weather-pause", "world", world.getName(), "minutes", minutes);
    }

    void commandStorm(CommandSender sender, String action, String world) {
        if (world == null) { p.commandStorm(sender, action); return; }
        if (p.storms == null || p.failed) { p.lang.send(sender, "faulted"); return; }
        if (!p.off(sender, p.storms.options().enabled())) runStorm(sender, action, p.getServer().getWorld(world));
    }

    void commandStorm(CommandSender sender, String action) {
        if (p.failed) {
            p.lang.send(sender, "faulted");
            return;
        }
        if (p.off(sender, p.storms != null && p.storms.options().enabled())) return;
        World world = sender instanceof Player player ? player.getWorld() : p.getServer().getWorlds().stream().findFirst().orElse(null);
        runStorm(sender, action, world);
    }

    private void runStorm(CommandSender sender, String action, World world) {
        if (world == null) { p.lang.send(sender, "storm.not-here"); return; }
        if (action != null) {
            if (!p.admin(sender)) return;
            if (world == null || !p.controls(world) || p.season.phase().equals("THAW") || !p.storms.options().enabled()) {
                p.lang.send(sender, "storm.not-here");
                return;
            }
            if (action.equals("stop")) {
                p.lang.send(sender, p.storms.stop(world) ? "storm.admin-stopped" : "storm.none-active");
                return;
            }
            p.storms.active(world).ifPresent(old -> p.storms.announceEnd(world, old));
            p.storms.start(world, action.equals("blizzard") ? at.vystorm.winter.world.WinterStorms.Kind.BLIZZARD : at.vystorm.winter.world.WinterStorms.Kind.SNOWSTORM);
            if (p.failed) { p.lang.send(sender, "faulted"); return; }
            p.lang.send(sender, "storm.admin-started", "kind", p.lang.plain(sender, "storm.kind." + action));
            return;
        }
        var outlook = p.stormOutlook(sender, world);
        p.lang.send(sender, outlook.key(), outlook.args());
    }

    WinterPlugin.Outlook stormOutlook(CommandSender sender, World world) {
        var kind = p.storms.active(world);
        long now = System.currentTimeMillis();
        var planned = p.storms.planned(world);
        if (kind.isPresent() && planned.isPresent()) return new WinterPlugin.Outlook("storm.status-active", "kind", p.lang.plain(sender, "storm.kind." + kind.get().key()), "minutes", Math.max(1, (planned.get().end() - now + 59_999) / 60_000));
        if (planned.isPresent()) return new WinterPlugin.Outlook("storm.status-next", "minutes", Math.max(1, (planned.get().start() - now + 59_999) / 60_000));
        return new WinterPlugin.Outlook("storm.status-none");
    }

    /** {@code /winter sled [list|top|create|finish|delete] [run]}. */
    void commandSled(CommandSender sender, String action, String rawName) {
        if (p.off(sender, p.on(WinterSwitches.Feature.SLED_RUNS)) || p.needs(sender, "sledding.enabled")) return;
        if (p.sledRuns == null) {
            p.lang.send(sender, "sled.unavailable");
            return;
        }
        String act = action == null ? "list" : action;
        String name = at.vystorm.winter.storage.SledRuns.name(rawName);
        switch (act) {
            case "list" -> {
                if (sender instanceof Player player) { p.lists.sleds(player, 0); return; }
                if (p.sledRuns.names().isEmpty()) {
                    p.lang.send(sender, "sled.none");
                    return;
                }
                p.lang.send(sender, "sled.list", "runs", String.join(", ", p.sledRuns.names()));
            }
            case "top" -> {
                var run = name == null ? null : p.sledRuns.run(name).orElse(null);
                if (run == null) {
                    p.lang.send(sender, "sled.unknown", "run", rawName == null ? "?" : rawName);
                    return;
                }
                if (run.best.isEmpty()) {
                    p.lang.send(sender, "sled.top-empty", "run", name);
                    return;
                }
                p.lang.send(sender, "sled.top-header", "run", name);
                for (int i = 0; i < run.best.size(); i++) p.lang.send(sender, "sled.top-line", "rank", i + 1, "player", run.best.get(i).name, "time", at.vystorm.winter.storage.SledRuns.format(run.best.get(i).millis));
            }
            case "create", "finish" -> {
                if (!sender.hasPermission("winter.admin")) {
                    p.lang.send(sender, "sled.no-permission");
                    return;
                }
                if (!(sender instanceof Player player)) {
                    p.lang.send(sender, "sled.players-only");
                    return;
                }
                if (name == null) {
                    p.lang.send(sender, "sled.bad-name");
                    return;
                }
                Location at = player.getLocation();
                if (!p.flags.allowed(WinterFlags.Key.SLEDDING, player, at, true)) return;
                var run = p.sledRuns.run(name).orElse(null);
                if (act.equals("finish") && (run == null || !at.getWorld().getName().equals(run.world))) {
                    p.lang.send(sender, "sled.finish-first", "run", name);
                    return;
                }
                editRun(sender, act, name, () -> {
                    if (!p.flags.allowed(WinterFlags.Key.SLEDDING, player, at, true)) return;
                    boolean ok = act.equals("create") ? p.sledRuns.start(name, at.getWorld().getName(), at.getX(), at.getY(), at.getZ())
                            : p.sledRuns.finish(name, at.getWorld().getName(), at.getX(), at.getY(), at.getZ());
                    if (!ok) {
                        p.lang.send(sender, act.equals("create") ? "sled.limit" : "sled.finish-first", "run", name);
                        return;
                    }
                    p.lang.send(sender, act.equals("create") ? "sled.start-set" : "sled.finish-set", "run", name);
                });
            }
            case "delete" -> {
                if (!sender.hasPermission("winter.admin")) {
                    p.lang.send(sender, "sled.no-permission");
                    return;
                }
                if (name == null || p.sledRuns.run(name).isEmpty()) p.lang.send(sender, "sled.unknown", "run", rawName == null ? "?" : rawName);
                else editRun(sender, act, name, () -> p.lang.send(sender, p.sledRuns.delete(name) ? "sled.deleted" : "sled.unknown", "run", name));
            }
            default -> p.lang.send(sender, "sled.usage");
        }
    }

    private void editRun(CommandSender sender, String action, String name, Runnable apply) {
        var run = p.sledRuns.run(name).orElse(null);
        if (run == null || (!action.equals("delete") && run.best.isEmpty())) { guarded(sender, apply); return; }
        var times = List.copyOf(run.best);
        var personalBests = Map.copyOf(run.personalBests);
        p.confirmAdmin(sender, p.lang.plain(sender, action.equals("delete") ? "sled-confirm-delete" : "sled-confirm-reset",
                "run", name, "count", Math.max(personalBests.size(), times.size())), () -> {
            if (!sender.hasPermission("winter.sled") || p.off(sender, p.on(WinterSwitches.Feature.SLED_RUNS)) || p.needs(sender, "sledding.enabled")) return;
            if (p.sledRuns.run(name).orElse(null) != run || !times.equals(run.best) || !personalBests.equals(run.personalBests)) p.lang.send(sender, "panel-unavailable");
            else apply.run();
        });
    }

    void commandSurrender(Player player) {
        if (p.duelsRefused(player)) return;
        guarded(player, () -> p.snowball.surrender(player));
    }

    void commandDuel(Player player, String name) {
        if (p.duelsRefused(player)) return;
        guarded(player, () -> {
            Player target = Bukkit.getPlayerExact(name);
            if (target == null || !player.canSee(target)) p.lang.send(player, "snowball-offline");
            else p.snowball.challenge(player, target);
        });
    }

    /** Pending gifts are a player's own data: winter.claim is enough, admins only get the console hint. */
    void commandClaims(CommandSender sender) {
        guarded(sender, () -> {
            if (sender instanceof Player player) {
                if (!sender.hasPermission("winter.claim")) p.lang.send(sender, "player-only");
                else if (p.failed) p.lang.send(sender, "faulted");
                else p.lang.send(sender, "claims", "pending", p.gifts.pending(player.getUniqueId()));
                return;
            }
            if (p.admin(sender)) p.lang.send(sender, "claims-console");
        });
    }

    void commandPreview(CommandSender sender, String input) {
        guarded(sender, () -> {
            if (!p.admin(sender) || p.off(sender, p.on(WinterSwitches.Feature.DATE_TOOLS))) return;
            LocalDate day = WinterPlugin.parseDate(input);
            if (day == null) {
                p.lang.send(sender, "invalid-date", "input", input);
                return;
            }
            var preview = p.settings.calendar().at(day);
            p.lang.send(sender, "preview", "date", day, "phase", label(sender, "panel-phase-", preview.phase()), "strength", Math.round(preview.intensity() * 100), "holiday", label(sender, "state-", p.holidayFor(day, preview)));
        });
    }

    void commandSetDate(CommandSender sender, String input) { setDate(sender, input); }

    boolean setDate(CommandSender sender, String input) {
        if (!p.admin(sender) || p.off(sender, p.on(WinterSwitches.Feature.DATE_TOOLS))) return false;
        LocalDate day = WinterPlugin.parseDate(input);
        if (day == null) {
            p.lang.send(sender, "invalid-date", "input", input);
            return false;
        }
        try {
            p.state.mode(day.toString(), false);
            modeChanged(sender);
            return !p.failed;
        } catch (RuntimeException failure) {
            p.storageFailure(failure);
            p.lang.send(sender, "faulted");
            return false;
        }
    }

    void commandResume(CommandSender sender) {
        guarded(sender, () -> {
            if (p.admin(sender) && !p.off(sender, p.on(WinterSwitches.Feature.DATE_TOOLS) || p.hasOverride())) {
                p.state.mode(null, false);
                modeChanged(sender);
                if (p.season.phase().equals("OFF")) {
                    LocalDate today = p.date(), next = sender instanceof Player ? p.nextWinter(today) : p.settings.calendar().nextStart(today);
                    p.lang.send(sender, "resume-off-season", "date", next, "days", java.time.temporal.ChronoUnit.DAYS.between(today, next));
                }
            }
        });
    }

    void confirmAdmin(CommandSender sender, String description, Runnable apply) {
        if (!p.admin(sender)) return;
        if (sender instanceof Player player) {
            p.core.dialogs().confirm(p.owner, player, p.lang.plain(player, "admin-confirm"), description,
                    () -> { if (p.isEnabled() && player.isOnline() && p.admin(player)) guarded(player, apply); },
                    () -> {}, p -> p.isOnline() && p.hasPermission("winter.admin"));
        } else {
            guarded(sender, apply);
        }
    }

    void commandThaw(CommandSender sender) {
        String worlds = p.thawWorlds();
        p.confirmAdmin(sender, p.lang.plain(sender, "admin-thaw-confirm", "worlds", worlds), () -> {
            if (worlds.equals(p.thawWorlds())) p.applyThaw(sender);
            else p.commandThaw(sender);
        });
    }

    void applyThaw(CommandSender sender) {
        guarded(sender, () -> {
            if (p.admin(sender)) {
                p.state.mode(null, true);
                modeChanged(sender);
                p.lang.send(sender, "thaw-hint");
            }
        });
    }

    void commandReload(CommandSender sender) {
        guarded(sender, () -> {
            if (!p.admin(sender)) return;
            p.reloadConfig();
            var proposedConfig = p.hubMode == null ? p.getConfig() : p.hubMode.apply(p.getConfig());
            var proposedSnowfall = at.vystorm.winter.world.Snowfall.Settings.read(proposedConfig);
            WinterSettings proposed = WinterSettings.read(proposedConfig);
            ColdModel.Settings proposedCold = ColdModel.Settings.read(proposedConfig);
            WarmthReserve.Settings proposedReserve = WarmthReserve.Settings.read(proposedConfig);
            AdventCalendar.Settings proposedCalendar = AdventCalendar.Settings.read(proposedConfig);
            var proposedDeepFreeze = at.vystorm.winter.world.DeepFreeze.Settings.read(proposedConfig);
            SnowballDuels.Settings proposedSnowball = SnowballDuels.Settings.read(proposedConfig);
            var proposedMissions = p.missions == null ? null : CommunityMissions.Settings.read(proposedConfig);
            WinterSwitches proposedSwitches = WinterSwitches.read(proposedConfig);
            if (p.snowball != null) p.snowball.save();
            if (p.failed) {
                p.lang.send(sender, "faulted");
                return;
            }
            p.generation++;
            if (p.weather != null) p.weather.close();
            p.tasks.cancel();
            if (p.coldLoop != null && (!proposedCold.equals(p.cold) || !proposedReserve.equals(p.reserve))) p.coldLoop.close();
            if (p.missions != null) p.missions.configure(proposedMissions);
            if (p.snowfall != null) p.snowfall.configure(proposedSnowfall);
            p.runtimeConfig = proposedConfig;
            p.reserve = proposedReserve;
            p.settings = proposed;
            p.cold = proposedCold;
            p.calendarSettings = proposedCalendar;
            p.snowballSettings = proposedSnowball;
            p.deepFreeze = proposedDeepFreeze;
            if (p.frostbites != null) p.frostbites.close();
            WinterSwitches previousSwitches = p.switches;
            p.switches = proposedSwitches;
            if (previousSwitches.on(WinterSwitches.Feature.TUTORIAL) != p.switches.on(WinterSwitches.Feature.TUTORIAL)) {
                try {
                    if (p.switches.on(WinterSwitches.Feature.TUTORIAL)) p.core.registerTutorial(p.owner);
                    else p.core.gui().unregisterMenu(p.owner, "tutorial");
                } catch (RuntimeException | LinkageError unavailable) {
                    p.getLogger().warning("Could not update the Winter tutorial entry: " + unavailable);
                }
            }
            WinterCommandTree.switchesReloaded(p.core == null ? null : p.core.command(), previousSwitches, proposedSwitches);
            if (p.snowball != null && !p.duelsOn()) p.snowball.disableDuels();
            if (p.rankingsReady) p.applyRankings();   // rankings.enabled, snowball fights and duels apply without a restart
            p.configureZones();
            p.syncBlizzardRegions();
            p.refresh();
            if (p.events != null) p.events.tick();
            p.startTasks();
            p.lang.send(sender, "reloaded");
        });
    }

    private void modeChanged(CommandSender sender) {
        if (p.snowball != null) p.snowball.disableDuels();
        p.generation++;
        if (p.coldLoop != null) p.coldLoop.close();
        p.refresh();
        if (p.weather != null) p.weather.close();
        if (p.events != null) p.events.tick();
        p.lang.send(sender, "changed");
    }

    String claim(CommandSender sender) {
        String feedback = claimOutcome(sender);
        p.lang.send(sender, feedback);
        return feedback;
    }

    private String claimOutcome(CommandSender sender) {
        if (!(sender instanceof Player player) || !sender.hasPermission("winter.claim")) return "player-only";
        if (p.failed) return "faulted";
        try {
            if (p.missions != null) p.missions.credit(player);
            // Holiday gifts follow the real date in every world: a fixed admin date only changes the look of the winter.
            p.creditHoliday(player, false);
            return switch (p.gifts.claim(player)) {
                case DELIVERED -> "gift";
                case EMPTY -> "no-gift";
                case FULL -> "full";
                case BUSY -> "gift-busy";
                case RECOVERY_REQUIRED -> "gift-recovery";
            };
        } catch (RuntimeException failure) {
            p.storageFailure(failure);
            return "faulted";
        }
    }
    /** The old admin gate: permission (also checked by the command tree) and no storage fault. */
    boolean admin(CommandSender sender) {
        if (!sender.hasPermission("winter.admin")) {
            p.lang.send(sender, "denied");
            return false;
        }
        if (p.failed) {
            p.lang.send(sender, "faulted");
            return false;
        }
        return true;
    }
}
