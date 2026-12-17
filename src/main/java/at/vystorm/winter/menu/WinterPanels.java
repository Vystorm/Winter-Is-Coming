package at.vystorm.winter.menu;

import at.vystorm.winter.*;

import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import at.vystorm.winter.season.AdventCalendar;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** Core panels for the calendar and the admin menu; the chest menus stay as fallback. Internal, not API. */
public final class WinterPanels {
    private WinterPanels() {}

    /** Internal, not API. */
    public static void register(WinterPlugin plugin, API core, CalendarMenu calendar, WinterAdminMenu admin, WinterPlayerMenu player) {
        Panels panels = core.gui().panels().of(plugin.owner());
        PlatformCompatInterface platform = core.compat().platform();
        WinterPlayerPanel.Actions playerActions = player.actions();
        PanelSpec.Builder playerPanel = PanelSpec.builder(plugin.lang().ref("player-panel-title"))
                .access(p -> plugin.isEnabled())
                .render(ctx -> WinterPlayerPanel.panel(ctx, player.overview(ctx.player()), playerActions, player))
                .dialogFallback(true).fallback(p -> player.openChest(p));
        // Core 0.71.0: picks started from the chest come back to this panel (screen when it can open, else the chest).
        if (contextFallbackAvailable()) playerPanel = WinterPicks.contextFallback(playerPanel, core, plugin, player);
        panels.register(WinterPlayerPanel.NAME, playerPanel.build());
        player.panelOpener(p -> open(plugin, panels, p, WinterPlayerPanel.NAME));
        CalendarPanel calendarPanel = new CalendarPanel(plugin, platform, calendar, calendarActions(plugin, calendar));
        WinterAdminPanel.Actions adminActions = adminActions(plugin, core.settings().config(), admin);
        panels.register(CalendarPanel.NAME, PanelSpec.builder(plugin.lang().ref("calendar-menu"))
                .access(p -> plugin.isEnabled() && !plugin.faulted() && plugin.calendarSettings().enabled() && p.hasPermission(CalendarMenu.PERMISSION))
                .render(calendarPanel::render).dialogFallback(true).fallback(calendar::openChest).build());
        calendar.panelOpener(p -> open(plugin, panels, p, CalendarPanel.NAME));
        panels.register(WinterAdminPanel.NAME, PanelSpec.builder(plugin.lang().ref("admin-title"))
                .access(p -> plugin.isEnabled() && !plugin.faulted() && adminMenuOn(plugin) && p.hasPermission(WinterAdminMenu.PERMISSION))
                .render(ctx -> WinterAdminPanel.panel(ctx, new WinterAdminPanel.Overview(plugin.date(), plugin.phaseName(), plugin.modeName(),
                        plugin.strengthPercent(), plugin.settings().changes(), plugin.clock().enabled(), plugin.snowfallSlider(),
                        WinterAdminPanel.building(plugin.building())), adminActions, plugin.on(WinterSwitches.Feature.DATE_TOOLS),
                        plugin.thawWorlds(), plugin.on(WinterSwitches.Feature.SPOTS) ? p -> plugin.lists().spots(p, 0) : null,
                        plugin.seasonMenus() == null ? null : p -> plugin.seasonMenus().worlds(p),
                        plugin.seasonMenus() == null || !plugin.on(WinterSwitches.Feature.BLIZZARD_ZONES) ? null : p -> plugin.seasonMenus().zones(p, 0)))
                .dialogFallback(true).fallback(admin::openChest).build());
        admin.panelOpener(p -> open(plugin, panels, p, WinterAdminPanel.NAME));
        // Keep the existing seasonal /vmenu entry, whose visibility differs from command access.
        plugin.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler public void quit(PlayerQuitEvent event) { calendarPanel.forget(event.getPlayer().getUniqueId()); }
        }, plugin.owner());
    }

    static boolean contextFallbackAvailable() {
        try { return Vystorm.vystorm_core.CoreApi.has("panel-fallback-context"); } catch (LinkageError olderCore) { return false; }
    }

    /** admin-menu.enabled (1.24.0); a plugin without switches read yet counts as on. Internal, not API. */
    public static boolean adminMenuOn(WinterPlugin plugin) {
        WinterSwitches switches = plugin.switches();
        return switches == null || switches.on(WinterSwitches.Feature.ADMIN_MENU);
    }

    static boolean open(WinterPlugin plugin, Panels panels, Player player, String name) {
        try { return panels.open(player, name) != PanelOpenResult.NONE; }
        catch (RuntimeException failure) {
            plugin.getLogger().fine("Core panel did not open; using chest menu: " + failure);
            return false;
        }
    }

    private static Result check(WinterPlugin plugin, Player player, String permission, String denied) {
        if (!player.hasPermission(permission)) return Result.error(plugin.lang().plain(player, denied));
        if (!plugin.isEnabled() || !player.isOnline()) return Result.error(plugin.lang().plain(player, "panel-unavailable"));
        if (plugin.faulted()) return Result.error(plugin.lang().plain(player, "faulted"));
        return Result.ok();
    }

    static CalendarPanel.Actions calendarActions(WinterPlugin plugin, CalendarMenu menu) {
        return new CalendarPanel.Actions() {
            public Result check(Player player) {
                Result allowed = WinterPanels.check(plugin, player, CalendarMenu.PERMISSION, "calendar-denied");
                if (!allowed.success()) return allowed;
                return plugin.calendarSettings().enabled() ? Result.ok() : Result.error(plugin.lang().plain(player, at.vystorm.winter.WinterSwitches.OFF_MESSAGE));
            }
            public Result openAll(Player player) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                menu.openAll(player);
                return plugin.faulted() ? Result.error(plugin.lang().plain(player, "faulted")) : Result.ok();
            }
            public Result openDoor(Player player, int day) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                if (day < 1 || day > AdventCalendar.DOORS) return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                var date = menu.today(player);
                if (AdventCalendar.state(day, date, menu.opened(player, date.getYear()).contains(day), plugin.calendarSettings().catchUp()) != AdventCalendar.Door.READY)
                    return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                menu.openDoor(player, day);
                return plugin.faulted() ? Result.error(plugin.lang().plain(player, "faulted")) : Result.ok();
            }
            public Result gifts(Player player) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                String feedback = plugin.claim(player);
                return Result.ok(plugin.lang().plain(player, feedback));
            }
        };
    }

    /** Internal, not API. */
    public static WinterAdminPanel.Actions adminActions(WinterPlugin plugin, ConfigEditorInterface config, WinterAdminMenu menu) {
        return new WinterAdminPanel.Actions() {
            public Result check(Player player) {
                Result allowed = WinterPanels.check(plugin, player, WinterAdminMenu.PERMISSION, "denied");
                if (!allowed.success() || adminMenuOn(plugin)) return allowed;
                return Result.error(plugin.lang().plain(player, WinterSwitches.OFF_MESSAGE));
            }
            private Result outcome(Player player) { return plugin.faulted() ? Result.error(plugin.lang().plain(player, "faulted")) : Result.ok(); }
            /** The date buttons need date-tools.enabled; with it off they name that switch. */
            private Result dateTools(Player player) {
                String needs = plugin.needsText(player, WinterSwitches.Feature.DATE_TOOLS.path());
                return needs == null ? Result.ok() : Result.error(needs);
            }
            public Result run(Player player, String action) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                if (("auto".equals(action) && !plugin.hasOverride()) || "winter".equals(action) || "next".equals(action)) {
                    Result tools = dateTools(player);
                    if (!tools.success()) return tools;
                }
                switch (action) {
                    case "auto" -> plugin.commandResume(player);
                    case "winter" -> plugin.commandSetDate(player, plugin.settings().calendar().nextPeak(plugin.date()).toString());
                    case "next" -> {
                        if (!plugin.clock().enabled()) return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                        plugin.nextSeason(player);
                    }
                    default -> { return Result.error(plugin.lang().plain(player, "panel-unavailable")); }
                }
                return outcome(player);
            }
            public Result thaw(Player player, String worlds) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                if (!worlds.equals(plugin.thawWorlds())) return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                plugin.applyThaw(player);
                return outcome(player);
            }
            public Result date(Player player, String date) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                Result tools = dateTools(player);
                if (!tools.success()) return tools;
                if (WinterPlugin.parseDate(date) == null) return Result.error(plugin.lang().plain(player, "invalid-date", "input", date));
                plugin.commandSetDate(player, date);
                return outcome(player);
            }
            public Result speed(Player player, double speed) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                if (!Double.isFinite(speed) || speed < WinterAdminMenu.MIN_SPEED || speed > WinterAdminMenu.MAX_SPEED)
                    return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                menu.applySpeed(player, (float) speed);
                return outcome(player);
            }
            public Result snowfall(Player player, double amount) {
                Result allowed = check(player);
                if (!allowed.success()) return allowed;
                if (!Double.isFinite(amount) || amount < 0 || amount > at.vystorm.winter.world.Snowfall.MAX_AMOUNT)
                    return Result.error(plugin.lang().plain(player, "panel-unavailable"));
                if (plugin.on(WinterSwitches.Feature.HUB_MODE) && at.vystorm.winter.world.Snowfall.sliderAmount((float) amount) == 0)
                    return Result.error(plugin.lang().plain(player, "hub-snowfall-required"));
                menu.applySnowfall(player, (float) amount);
                return outcome(player);
            }
            public void settings(Player player) {
                if (check(player).success()) config.open(player, plugin.getName());
            }
            public void lamp(Player player) { if (check(player).success() && !plugin.needs(player, "lamps.enabled")) plugin.lamps().toggle(player); }
        };
    }
}
