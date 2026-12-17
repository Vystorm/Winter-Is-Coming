package at.vystorm.winter.menu;

import at.vystorm.winter.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.compat.dialog.*;
import at.vystorm.winter.season.LocalSeasons;
import at.vystorm.winter.season.SeasonRules;
import at.vystorm.winter.season.SeasonRules.Key;
import at.vystorm.winter.season.SeasonRules.Rule;
import at.vystorm.winter.world.BlizzardZones;
import at.vystorm.winter.world.SnowZones;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Season settings per world and per season spot, and the permanent blizzard zones (1.32.0): the commands
 * {@code /winter season} and {@code /winter blizzard} and their chest menus (reached from the admin menu and the spot
 * list). Every change applies at once, without a reload.
 * Internal, not API.
 */
public final class SeasonMenus {
    static final String PERMISSION = "winter.admin";
    private static final int PAGE_SIZE = 18;
    private final WinterPlugin plugin;
    private final API core;

    /** Internal, not API. */
    public SeasonMenus(WinterPlugin plugin, API core) { this.plugin = plugin; this.core = core; }

    // ---- shared helpers -------------------------------------------------------------------------------------------

    private boolean allowed(CommandSender sender) {
        return plugin.isEnabled() && !plugin.faulted() && sender.hasPermission(PERMISSION)
                && (!(sender instanceof Player p) || p.isOnline());
    }

    /** One chest page; a click runs its action with the click kind: +1 left, -1 right, 0 shift (inherit / reset). */
    private final class Page {
        final Player player;
        final Inventory inventory;
        final Map<Integer, Consumer<Integer>> actions = new HashMap<>();
        Page(Player player, String title) {
            this.player = player;
            inventory = core.gui().createInventory(plugin.owner(), null, player.getUniqueId(), 27, title, new GuiCallbacks() {
                @Override public void click(InventoryClickEvent event) {
                    event.setCancelled(true);
                    Consumer<Integer> action = actions.get(event.getRawSlot());
                    int kind = event.isShiftClick() ? 0 : event.isRightClick() ? -1 : 1;
                    if (action != null) PlayerThreads.next(plugin, player, () -> {
                        if (allowed(player) && inventory.equals(core.compat().inventory().top(player.getOpenInventory()))) action.accept(kind);
                    });
                }
            });
        }
        void item(int slot, Material icon, String key, Consumer<Integer> action, Object... args) {
            inventory.setItem(slot, plugin.lang().name(new ItemStack(icon), player, key, args));
            if (action != null) actions.put(slot, action);
        }
        void item(int slot, Material icon, String key, String loreKey, Consumer<Integer> action, Object... args) {
            var lang = plugin.lang();
            inventory.setItem(slot, lang.lore(lang.name(new ItemStack(icon), player, key, args), player, loreKey, args));
            if (action != null) actions.put(slot, action);
        }
        void show() { player.openInventory(inventory); }
    }

    /** A value as players read it: on/off, a season or mode name, or the number. */
    String value(CommandSender to, Object value) {
        if (value == null) return "-";
        if (value instanceof Boolean b) return plugin.lang().plain(to, b ? "season-value-true" : "season-value-false");
        if (value instanceof String s) return plugin.lang().plain(to, "season-value-" + s);
        if (value instanceof Double d) return d == Math.rint(d) ? String.valueOf(d.intValue()) : String.valueOf(d);
        return String.valueOf(value);
    }

    private String seasonName(CommandSender to, SeasonRules.Local local) {
        return plugin.lang().plain(to, "season-name-" + local.season().name().toLowerCase(Locale.ROOT));
    }

    private static Material icon(Key key) {
        return switch (key) {
            case ACTIVE -> Material.LEVER; case SEASON -> Material.OAK_SAPLING; case MODE -> Material.CLOCK;
            case LENGTH_DAYS -> Material.REPEATER; case OFFSET_DAYS -> Material.COMPASS; case PLANTS -> Material.POPPY;
            case SNOW -> Material.SNOW_BLOCK; case SNOW_STRENGTH -> Material.SNOW; case COLD -> Material.BLUE_ICE;
            case COLD_STRENGTH -> Material.POWDER_SNOW_BUCKET;
        };
    }
    private static Material icon(BlizzardZones.Key key) {
        return switch (key) {
            case DENSITY -> Material.SNOWBALL; case WIND -> Material.FEATHER; case FOG -> Material.LIGHT_GRAY_STAINED_GLASS;
            case DAMAGE -> Material.IRON_SWORD; case BUILDUP -> Material.SNOW_BLOCK; case SOUND -> Material.NOTE_BLOCK;
        };
    }

    // ---- /winter season ---------------------------------------------------------------------------------------------

    /** {@code /winter season}: the season where the player stands and where it comes from. Internal, not API. */
    public void here(CommandSender sender) {
        if (!(sender instanceof Player player)) { plugin.lang().send(sender, "sled.players-only"); return; }
        LocalSeasons locals = plugin.locals();
        if (locals == null) return;
        Location at = player.getLocation();
        var here = locals.here(player.getWorld().getUID(), at.getX(), at.getY(), at.getZ());
        var local = plugin.localAt(at);
        plugin.lang().send(player, "season-here", "season", seasonName(player, local), "strength", Math.round(local.intensity() * 100),
                "snow", Math.round(local.snowIntensity() * 100), "source", plugin.lang().plain(player, "season-source-" + here.source().name().toLowerCase(Locale.ROOT),
                        "name", here.name() == null ? "" : here.name()));
    }

    /** {@code /winter season world|spot NAME KEY VALUE}; VALUE {@code inherit} removes the place's own value. */
    public void set(CommandSender sender, String kind, String name, String keyText, String valueText) {
        if (!allowed(sender)) { plugin.lang().send(sender, "denied"); return; }
        Optional<Key> key = Key.byPath(keyText);
        if (key.isEmpty()) {
            plugin.lang().send(sender, "season-bad-key", "key", keyText, "keys", String.join(", ", Arrays.stream(Key.values()).map(Key::path).toList()));
            return;
        }
        Object value = null;
        if (!"inherit".equalsIgnoreCase(valueText)) {
            try { value = key.get().parse(valueText); }
            catch (RuntimeException bad) { plugin.lang().send(sender, "season-bad-value", "value", valueText, "key", key.get().path()); return; }
        }
        if ("spot".equals(kind)) {
            if (plugin.off(sender, plugin.on(WinterSwitches.Feature.SPOTS))) return;
            String spot = name.toLowerCase(Locale.ROOT);
            if (plugin.zones() == null || !plugin.zones().spots().containsKey(spot)) { plugin.lang().send(sender, "spot-missing", "name", spot); return; }
            setSpot(sender, spot, key.get(), value);
        } else {
            World world = Bukkit.getWorld(name);
            if (world == null) { plugin.lang().send(sender, "season-no-world", "name", name); return; }
            setWorld(sender, world.getName(), key.get(), value);
        }
    }

    private void setWorld(CommandSender sender, String world, Key key, Object value) {
        String path = "seasons.worlds." + world + "." + key.path();
        for (var config : new LinkedHashSet<>(List.of(plugin.getConfig(), plugin.runtimeConfig()))) {
            config.set(path, value);
            var own = config.getConfigurationSection("seasons.worlds." + world);
            if (own != null && own.getKeys(false).isEmpty()) config.set("seasons.worlds." + world, null);
        }
        plugin.saveConfig();
        plugin.configureLocals();
        changed(Bukkit.getWorld(world));
        answer(sender, plugin.lang().plain(sender, "season-target-world", "name", world), key, value,
                plugin.locals() == null ? null : SeasonRules.resolve(plugin.locals().worldRule(world), plugin.locals().global()));
    }

    private void setSpot(CommandSender sender, String spot, Key key, Object value) {
        SnowZones zones = plugin.zones();
        try {
            zones.rule(spot, zones.rule(spot).with(key, value));
        } catch (IOException failure) {
            plugin.storageFailure(failure);
            return;
        }
        changed(Bukkit.getWorld(zones.spots().get(spot).world()));
        String world = worldName(zones.spots().get(spot).world());
        answer(sender, plugin.lang().plain(sender, "season-target-spot", "name", spot), key, value, plugin.locals() == null ? null
                : SeasonRules.resolve(zones.rule(spot), plugin.locals().worldRule(world), plugin.locals().global()));
    }

    private void answer(CommandSender sender, String target, Key key, Object value, SeasonRules.Resolved resolved) {
        String name = plugin.lang().plain(sender, "season-key-" + key.path());
        if (value != null) plugin.lang().send(sender, "season-set", "target", target, "key", name, "value", value(sender, value));
        else plugin.lang().send(sender, "season-unset", "target", target, "key", name, "value", resolved == null ? "-" : value(sender, resolvedValue(resolved, key)));
    }

    static Object resolvedValue(SeasonRules.Resolved r, Key key) {
        return switch (key) {
            case ACTIVE -> r.active(); case SEASON -> r.season(); case MODE -> r.mode().name().toLowerCase(Locale.ROOT);
            case LENGTH_DAYS -> r.lengthDays(); case OFFSET_DAYS -> r.offsetDays(); case PLANTS -> r.plants(); case SNOW -> r.snow();
            case SNOW_STRENGTH -> r.snowStrength(); case COLD -> r.cold(); case COLD_STRENGTH -> r.coldStrength();
        };
    }

    /** The world's snow and plants are looked at again soon (its done chunks wake up). */
    private void changed(World world) {
        if (world != null && plugin.terrain() != null) plugin.terrain().prioritize(world.getUID(), 0, 0, -1);
    }

    private static String worldName(UUID id) { World w = Bukkit.getWorld(id); return w == null ? id.toString() : w.getName(); }

    // ---- season menus ------------------------------------------------------------------------------------------------

    /** The loaded overworlds with their season now; a click opens the world's settings. Internal, not API. */
    public void worlds(Player player) {
        if (!allowed(player) || plugin.locals() == null) return;
        var lang = plugin.lang();
        Page menu = new Page(player, lang.text(player, "menu-world-seasons"));
        int slot = 0;
        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() != World.Environment.NORMAL || slot >= PAGE_SIZE) continue;
            var local = plugin.locals().world(world.getUID());
            String name = world.getName();
            menu.item(slot++, plugin.settings().includes(world) ? Material.FILLED_MAP : Material.MAP, "menu-world-row", "menu-world-row-lore",
                    k -> worldRules(player, name), "world", name, "season", seasonName(player, local), "strength", Math.round(local.intensity() * 100));
        }
        menu.item(22, Material.COMPASS, "admin-back", k -> plugin.commandAdmin(player));
        menu.show();
    }

    void worldRules(Player player, String world) {
        if (plugin.locals() == null) return;
        rules(player, plugin.lang().text(player, "season-target-world", "name", world), plugin.locals().worldRule(world),
                SeasonRules.resolve(plugin.locals().worldRule(world), plugin.locals().global()),
                (key, value) -> setWorld(player, world, key, value), () -> worldRules(player, world), () -> worlds(player), null,
                plugin.locals().world(Bukkit.getWorld(world) == null ? new UUID(0, 0) : Bukkit.getWorld(world).getUID()));
    }

    /** A spot's settings, with "remove spot"; opened from the spot list. */
    void spotRules(Player player, String spot) {
        SnowZones zones = plugin.zones();
        if (zones == null || plugin.locals() == null || !zones.spots().containsKey(spot)) { plugin.lists().spots(player, 0); return; }
        String world = worldName(zones.spots().get(spot).world());
        rules(player, plugin.lang().text(player, "season-target-spot", "name", spot), zones.rule(spot),
                SeasonRules.resolve(zones.rule(spot), plugin.locals().worldRule(world), plugin.locals().global()),
                (key, value) -> setSpot(player, spot, key, value), () -> spotRules(player, spot), () -> plugin.lists().spots(player, 0),
                () -> plugin.commandSpot(player, "remove", spot, null), plugin.locals().spot(spot));
    }

    private void rules(Player player, String title, Rule own, SeasonRules.Resolved resolved, java.util.function.BiConsumer<Key, Object> set,
                       Runnable reopen, Runnable back, Runnable remove, SeasonRules.Local now) {
        if (!allowed(player)) return;
        var lang = plugin.lang();
        Page menu = new Page(player, lang.text(player, "menu-season-title", "target", title));
        int slot = 0;
        for (Key key : Key.values()) {
            Object mine = own.get(key);
            String shown = mine != null ? lang.plain(player, "menu-rule-own", "value", value(player, mine))
                    : lang.plain(player, "menu-rule-inherited", "value", value(player, resolvedValue(resolved, key)));
            menu.item(slot++, icon(key), "menu-rule-row", "menu-rule-lore", kind -> {
                set.accept(key, kind == 0 ? null : key.step(mine, kind));
                reopen.run();
            }, "name", lang.plain(player, "season-key-" + key.path()), "value", shown);
        }
        if (now != null) menu.item(18, Material.CLOCK, "menu-season-now", null, "season", seasonName(player, now),
                "strength", Math.round(now.intensity() * 100), "snow", Math.round(now.snowIntensity() * 100));
        menu.item(22, Material.COMPASS, "admin-back", k -> back.run());
        if (remove != null) menu.item(26, Material.BARRIER, "menu-spot-remove", k -> remove.run());
        menu.show();
    }

    // ---- /winter blizzard -------------------------------------------------------------------------------------------

    private boolean zonesOff(CommandSender sender) {
        return plugin.off(sender, plugin.on(WinterSwitches.Feature.BLIZZARD_ZONES)) || plugin.blizzardStore() == null;
    }

    /** Internal, not API. */
    public void blizzard(CommandSender sender, String action, String name, String a, String b) {
        if (!allowed(sender)) { plugin.lang().send(sender, "denied"); return; }
        if (zonesOff(sender)) return;
        BlizzardZones zones = plugin.blizzardStore();
        String key = name == null ? null : name.toLowerCase(Locale.ROOT);
        try {
            switch (action) {
                case "add" -> {
                    if (!(sender instanceof Player player)) { plugin.lang().send(sender, "sled.players-only"); return; }
                    if (!key.matches("[a-z0-9_-]{1,32}")) { plugin.lang().send(sender, "spot-invalid"); return; }
                    int radius = 32;
                    if (a != null) try { radius = Integer.parseInt(a); } catch (NumberFormatException bad) { plugin.lang().send(sender, "blizzard-bad-value", "value", a, "key", "radius"); return; }
                    radius = Math.clamp(radius, 4, 500);
                    World world = player.getWorld();
                    Location at = player.getLocation();
                    var previous = zones.zones().get(key);
                    var zone = new BlizzardZones.Zone(world.getUID(), at.getBlockX(), at.getBlockZ(), radius, world.getMinHeight(), world.getMaxHeight(),
                            previous == null ? BlizzardZones.Strength.STRONG : previous.strength());
                    zones.put(key, zone);
                    zonesChanged(world);
                    plugin.lang().send(sender, "blizzard-added", "name", key, "radius", radius);
                }
                case "remove" -> {
                    var zone = zones.zones().get(key);
                    if (zone == null) { plugin.lang().send(sender, "blizzard-missing", "name", key); return; }
                    Runnable apply = () -> {
                        try {
                            if (!plugin.blizzardStore().remove(key)) return;
                        } catch (IOException failure) { plugin.storageFailure(failure); return; }
                        zonesChanged(Bukkit.getWorld(zone.world()));
                        plugin.lang().send(sender, "blizzard-removed", "name", key);
                    };
                    if (sender instanceof Player) plugin.confirmAdmin(sender, plugin.lang().plain(sender, "blizzard-confirm-remove", "zone", key), apply);
                    else apply.run();
                }
                case "set" -> {
                    var zone = zones.zones().get(key);
                    if (zone == null) { plugin.lang().send(sender, "blizzard-missing", "name", key); return; }
                    var setting = BlizzardZones.Key.byPath(a == null ? "" : a);
                    if (setting.isEmpty()) {
                        plugin.lang().send(sender, "blizzard-bad-key", "key", String.valueOf(a), "keys",
                                String.join(", ", Arrays.stream(BlizzardZones.Key.values()).map(BlizzardZones.Key::path).toList()));
                        return;
                    }
                    BlizzardZones.Strength next;
                    try { next = zone.strength().with(setting.get(), b); }
                    catch (RuntimeException bad) { plugin.lang().send(sender, "blizzard-bad-value", "value", String.valueOf(b), "key", setting.get().path()); return; }
                    zones.put(key, zone.with(next));
                    zonesChanged(Bukkit.getWorld(zone.world()));
                    plugin.lang().send(sender, "blizzard-set", "name", key, "key", plugin.lang().plain(sender, "blizzard-key-" + setting.get().path()),
                            "value", value(sender, next.get(setting.get())));
                }
                case "preset" -> {
                    var zone = zones.zones().get(key);
                    if (zone == null) { plugin.lang().send(sender, "blizzard-missing", "name", key); return; }
                    var preset = BlizzardZones.Strength.preset(a);
                    if (preset.isEmpty()) { plugin.lang().send(sender, "blizzard-bad-value", "value", String.valueOf(a), "key", "preset"); return; }
                    zones.put(key, zone.with(preset.get()));
                    zonesChanged(Bukkit.getWorld(zone.world()));
                    plugin.lang().send(sender, "blizzard-preset", "name", key, "preset", plugin.lang().plain(sender, "menu-preset-" + a.toLowerCase(Locale.ROOT)));
                }
                default -> {
                    if (zones.zones().isEmpty()) { plugin.lang().send(sender, "blizzard-none"); return; }
                    plugin.lang().send(sender, "blizzard-list", "zones", String.join(", ", zones.zones().entrySet().stream()
                            .map(e -> e.getKey() + " (" + location(e.getValue()) + ")").toList()));
                }
            }
        } catch (IOException failure) {
            plugin.storageFailure(failure);
        }
    }

    static String location(BlizzardZones.Zone zone) {
        return worldName(zone.world()) + " " + zone.x() + ", " + zone.z() + ", r" + zone.radius();
    }

    private void zonesChanged(World world) {
        plugin.syncBlizzardRegions();
        changed(world);
    }

    // ---- blizzard menus -----------------------------------------------------------------------------------------------

    /** Internal, not API. */
    public void zones(Player player, int requested) {
        if (!allowed(player) || zonesOff(player)) return;
        var lang = plugin.lang();
        var names = List.copyOf(plugin.blizzardStore().zones().keySet());
        int last = WinterLists.lastPage(names.size()), page = Math.clamp(requested, 0, last);
        Page menu = new Page(player, lang.text(player, "menu-blizzard-zones") + " (" + (page + 1) + "/" + (last + 1) + ")");
        for (int i = page * PAGE_SIZE; i < Math.min(names.size(), (page + 1) * PAGE_SIZE); i++) {
            String name = names.get(i);
            menu.item(i % PAGE_SIZE, Material.POWDER_SNOW_BUCKET, "menu-blizzard-row", k -> zone(player, name, page),
                    "zone", name, "location", location(plugin.blizzardStore().zones().get(name)));
        }
        if (page > 0) menu.item(18, Material.ARROW, "menu-previous", k -> zones(player, page - 1));
        if (page < last) menu.item(26, Material.ARROW, "menu-next", k -> zones(player, page + 1));
        menu.item(22, Material.COMPASS, "admin-back", k -> plugin.commandAdmin(player));
        menu.item(24, Material.WRITABLE_BOOK, "menu-add-blizzard", k -> addHere(player, page));
        menu.show();
    }

    void zone(Player player, String name, int page) {
        if (!allowed(player) || zonesOff(player)) return;
        var zone = plugin.blizzardStore().zones().get(name);
        if (zone == null) { zones(player, page); return; }
        var lang = plugin.lang();
        Page menu = new Page(player, lang.text(player, "menu-blizzard-title", "zone", name));
        int slot = 0;
        for (BlizzardZones.Key key : BlizzardZones.Key.values()) {
            Object current = zone.strength().get(key);
            menu.item(slot++, icon(key), "menu-rule-row", "menu-zone-lore", kind -> {
                Object next = kind == 0 ? key.steps().getFirst() : key.step(current, kind);
                blizzard(player, "set", name, key.path(), String.valueOf(next));
                zone(player, name, page);
            }, "name", lang.plain(player, "blizzard-key-" + key.path()), "value", value(player, current));
        }
        int presetSlot = 9;
        for (String preset : List.of("light", "strong", "extreme")) {
            Material icon = switch (preset) { case "light" -> Material.WHITE_WOOL; case "strong" -> Material.PACKED_ICE; default -> Material.BLUE_ICE; };
            menu.item(presetSlot++, icon, "menu-preset-" + preset, k -> {
                blizzard(player, "preset", name, preset, null);
                zone(player, name, page);
            });
        }
        menu.item(18, Material.MAP, "menu-blizzard-row", null, "zone", name, "location", location(zone));
        menu.item(22, Material.COMPASS, "admin-back", k -> zones(player, page));
        menu.item(26, Material.BARRIER, "menu-blizzard-remove", k -> blizzard(player, "remove", name, null, null));
        menu.show();
    }

    private void addHere(Player player, int page) {
        var lang = plugin.lang();
        var fields = new ArrayList<DialogInput>();
        fields.add(DialogInput.text("name", lang.component(player, "menu-name")).maxLength(32).build());
        fields.add(DialogInput.numberRange("radius", lang.component(player, "menu-radius"), 4, 500).step(1).initial(32f).build());
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, "menu-add-blizzard"), List.of(), fields,
                List.of(new DialogButton(lang.component(player, "menu-add-blizzard"), (p, values) -> {
                    if (!allowed(p)) return;
                    String name = values.getText("name");
                    if (name == null) return;
                    Float radius = values.getFloat("radius");
                    blizzard(p, "add", name.trim(), radius == null ? null : String.valueOf(Math.round(radius)), null);
                })), p -> allowed(p), () -> zones(player, page), lang.text(player, "admin-back"), 1));
    }
}
