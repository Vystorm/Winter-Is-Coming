package at.vystorm.winter.menu;

import at.vystorm.winter.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.compat.dialog.*;
import at.vystorm.winter.storage.SledRuns;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Inventory browsers shared by the commands, panels and chest menus. Internal, not API. */
public final class WinterLists {
    private static final int PAGE_SIZE = 18;
    private final WinterPlugin plugin;
    private final API core;

    /** Internal, not API. */
    public WinterLists(WinterPlugin plugin, API core) { this.plugin = plugin; this.core = core; }

    private boolean allowed(Player player, boolean spots) {
        return plugin.isEnabled() && !plugin.faulted() && player.isOnline()
                && player.hasPermission(spots ? "winter.admin" : "winter.sled")
                && plugin.on(spots ? WinterSwitches.Feature.SPOTS : WinterSwitches.Feature.SLED_RUNS)
                && (spots || plugin.switches().on("sledding.enabled"));
    }

    private final class Page {
        final Player player;
        final Inventory inventory;
        final Map<Integer, Runnable> actions = new HashMap<>();

        Page(Player player, String title, boolean spots) {
            this.player = player;
            inventory = core.gui().createInventory(plugin.owner(), null, player.getUniqueId(), 27, title, new GuiCallbacks() {
                @Override public void click(InventoryClickEvent event) {
                    event.setCancelled(true);
                    Runnable action = actions.get(event.getRawSlot());
                    if (action != null) PlayerThreads.next(plugin, player, () -> {
                        if (allowed(player, spots) && inventory.equals(core.compat().inventory().top(player.getOpenInventory()))) action.run();
                    });
                }
            });
        }
        void item(int slot, Material icon, String key, Runnable action, Object... args) {
            inventory.setItem(slot, plugin.lang().name(new ItemStack(icon), player, key, args));
            if (action != null) actions.put(slot, action);
        }
        void show() { player.openInventory(inventory); }
    }

    /** Internal, not API. */
    public void sleds(Player player, int page) { browse(player, page, false); }
    void spots(Player player, int page) { browse(player, page, true); }

    /** Internal, not API. */
    public static int lastPage(int size) { return Math.max(0, size - 1) / PAGE_SIZE; }

    private void browse(Player player, int requested, boolean spots) {
        if (!allowed(player, spots)) return;
        var names = (spots ? plugin.zones().spots().keySet() : plugin.runs().names()).stream().sorted().toList();
        int last = lastPage(names.size()), page = Math.clamp(requested, 0, last);
        Page menu = new Page(player, plugin.lang().text(player, spots ? "menu-season-spots" : "menu-sled-runs") + " (" + (page + 1) + "/" + (last + 1) + ")", spots);
        for (int i = page * PAGE_SIZE; i < Math.min(names.size(), (page + 1) * PAGE_SIZE); i++) {
            String name = names.get(i);
            // 1.32.0: a click opens the spot's season settings (with "remove spot" there)
            if (spots) menu.item(i % PAGE_SIZE, Material.COMPASS, "menu-spot-row-edit", () -> {
                        if (plugin.seasonMenus() != null) plugin.seasonMenus().spotRules(player, name);
                        else plugin.commandSpot(player, "remove", name, null);
                    }, "spot", name, "location", WinterPlugin.spotLocation(plugin.zones().spots().get(name)));
            else menu.item(i % PAGE_SIZE, Material.OAK_BOAT, "menu-run-row", () -> leaderboard(player, name, page), "run", name);
        }
        if (page > 0) menu.item(18, Material.ARROW, "menu-previous", () -> browse(player, page - 1, spots));
        if (page < last) menu.item(26, Material.ARROW, "menu-next", () -> browse(player, page + 1, spots));
        menu.item(22, Material.COMPASS, "admin-back", () -> {
            if (spots) plugin.commandAdmin(player); else plugin.commandRoot(player);
        });
        if (player.hasPermission("winter.admin")) menu.item(24, Material.WRITABLE_BOOK, spots ? "menu-add-spot" : "menu-set-start",
                () -> addHere(player, spots, page));
        menu.show();
    }

    private void leaderboard(Player player, String name, int page) {
        var run = plugin.runs().run(name).orElse(null);
        if (run == null) { sleds(player, page); return; }
        Page menu = new Page(player, plugin.lang().text(player, "sled.top-header", "run", name), false);
        if (run.best.isEmpty()) menu.item(4, Material.CLOCK, "sled.top-empty", null, "run", name);
        for (int i = 0; i < run.best.size(); i++) {
            var time = run.best.get(i);
            menu.item(i, Material.CLOCK, "sled.top-line", null, "rank", i + 1, "player", time.name, "time", SledRuns.format(time.millis));
        }
        menu.item(22, Material.COMPASS, "admin-back", () -> sleds(player, page));
        if (player.hasPermission("winter.admin")) {
            menu.item(23, Material.OAK_BOAT, "menu-set-start", () -> plugin.commandSled(player, "create", name));
            menu.item(24, Material.TARGET, "menu-set-finish", () -> plugin.commandSled(player, "finish", name));
        }
        menu.show();
    }

    private void addHere(Player player, boolean spots, int page) {
        if (!player.hasPermission("winter.admin")) return;
        var lang = plugin.lang();
        String key = spots ? "menu-add-spot" : "menu-set-start";
        var fields = new ArrayList<DialogInput>();
        fields.add(DialogInput.text("name", lang.component(player, "menu-name")).maxLength(spots ? 32 : 24).build());
        if (spots) fields.add(DialogInput.numberRange("radius", lang.component(player, "menu-radius"), 8, 2000).step(1).initial(64f).build());
        core.dialogs().open(plugin.owner(), player, new DialogRequest(lang.component(player, key), List.of(), fields,
                List.of(new DialogButton(lang.component(player, key), (p, values) -> {
                    if (!allowed(p, spots) || !p.hasPermission("winter.admin")) return;
                    String name = values.getText("name");
                    if (name == null) return;
                    if (spots) {
                        Float radius = values.getFloat("radius");
                        plugin.commandSpot(p, "add", name.trim(), radius == null ? 64 : Math.round(radius));
                    } else plugin.commandSled(p, "create", name.trim());
                })), p -> allowed(p, spots) && p.hasPermission("winter.admin"), () -> browse(player, page, spots), lang.text(player, "admin-back"), 1));
    }
}
