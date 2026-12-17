package at.vystorm.winter.menu;

import at.vystorm.winter.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.season.AdventCalendar.Door;
import java.time.LocalDate;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Daily Advent calendar with a panel opener and the original chest fallback. Internal, not API. */
public final class CalendarMenu implements Listener {
    /** Internal, not API. */
    public static final String PERMISSION = "winter.calendar";
    private static final int INFO_SLOT = 49, GIFTS_SLOT = 53;
    private static final int[] LAYOUT = AdventCalendar.layout();
    private final WinterPlugin plugin;
    private final API core;
    /** Internal, not API. */
    public CalendarMenu(WinterPlugin plugin, API core) {
        this.plugin = plugin;
        this.core = core;
    }
    private java.util.function.Predicate<Player> panelOpener = player -> false;
    void panelOpener(java.util.function.Predicate<Player> opener) {
        panelOpener = opener;
    }

    /** Core main menu entry (November and December); /winter calendar works without it. */
    public void register() {
        try {
            var lang = plugin.lang();
            core.gui().registerMenu(plugin.owner(), "advent-calendar", lang.ref("calendar-menu"), Material.CHEST,
                    p -> plugin.calendarSettings().enabled() && p.hasPermission(PERMISSION) && today(p).getMonthValue() >= 11,
                    this::open, MenuCategory.WORLD.group(), lang.ref("calendar-menu-desc"));
        } catch (RuntimeException unavailable) {
            plugin.getLogger().info("Core menu entry for the Advent calendar unavailable: " + unavailable);
        }
    }

    /** Real calendar date: administrative date previews never open real doors. */
    public LocalDate today() {
        return LocalDate.now(plugin.settings().zone());
    }
    /** The calendar follows the real date for everyone, admins included: a fixed admin date only changes the look. */
    public LocalDate today(Player player) {
        return today();
    }
    Set<Integer> opened(Player player, int year) {
        return plugin.calendarStore().opened(player.getUniqueId(), year);
    }

    /** Internal, not API. */
    public void open(Player player) {
        if (!plugin.calendarSettings().enabled()) {
            plugin.lang().send(player, at.vystorm.winter.WinterSwitches.OFF_MESSAGE);
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            plugin.lang().send(player, "calendar-denied");
            return;
        }
        if (panelOpener.test(player)) return;
        openChest(player);
    }

    void openChest(Player player) {
        var s = plugin.calendarSettings();
        if (!s.enabled()) {
            plugin.lang().send(player, at.vystorm.winter.WinterSwitches.OFF_MESSAGE);
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            plugin.lang().send(player, "calendar-denied");
            return;
        }
        LocalDate today = today(player);
        Inventory[] holder = new Inventory[1];
        holder[0] = core.gui().createInventory(plugin.owner(), null, player.getUniqueId(), AdventCalendar.MENU_SIZE,
                plugin.lang().text(player, "calendar-title", "year", today.getYear()), new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        int slot = event.getRawSlot();
                        if (slot == 45 || slot == 52) {
                            PlayerThreads.next(plugin, player, () -> {
                                if (!player.isOnline() || !holder[0].equals(core.compat().inventory().top(player.getOpenInventory()))) return;
                                if (slot == 45) WinterPlayerMenu.hub(core, player); else player.closeInventory();
                            });
                            return;
                        }
                        if (slot == 48) {
                            PlayerThreads.next(plugin, player, () -> {
                                if (player.isOnline() && holder[0].equals(core.compat().inventory().top(player.getOpenInventory()))) {
                                    openAll(player);
                                    if (!plugin.faulted()) fill(holder[0], player);
                                }
                            });
                            return;
                        }
                        int day = dayAt(slot);
                        if (day > 0) PlayerThreads.next(plugin, player, () -> {
                            if (!player.isOnline()) return;
                            openDoor(player, day);
                            if (!plugin.faulted()) fill(holder[0], player);
                        });
                        else if (slot == GIFTS_SLOT) PlayerThreads.next(plugin, player, () -> {
                            if (!player.isOnline()) return;
                            if (!holder[0].equals(core.compat().inventory().top(player.getOpenInventory()))) return;
                            if (!plugin.calendarSettings().enabled() || !player.hasPermission(PERMISSION)) return;
                            String feedback = plugin.claim(player);
                            if (!plugin.faulted()) fill(holder[0], player);
                            holder[0].setItem(51, plugin.lang().name(new ItemStack(Material.PAPER), player, feedback));
                        });
                    }
                });
        fill(holder[0], player);
        player.openInventory(holder[0]);
    }

    /** Door number in a menu slot, 0 for any other slot. Internal, not API. */
    public static int dayAt(int slot) {
        for (int i = 0; i < LAYOUT.length; i++) if (LAYOUT[i] == slot) return i + 1;
        return 0;
    }

    private void fill(Inventory inventory, Player player) {
        var lang = plugin.lang();
        var s = plugin.calendarSettings();
        LocalDate today = today(player);
        int year = today.getYear();
        Set<Integer> opened = opened(player, year);
        for (int slot = 0; slot < 45; slot++) inventory.setItem(slot, blank(slot % 2 == 0 ? Material.RED_STAINED_GLASS_PANE : Material.GREEN_STAINED_GLASS_PANE));
        for (int slot = 45; slot < 54; slot++) inventory.setItem(slot, blank(Material.WHITE_STAINED_GLASS_PANE));
        for (int day = 1; day <= AdventCalendar.DOORS; day++) {
            Door door = AdventCalendar.state(day, today, opened.contains(day), s.catchUp());
            AdventCalendar.Reward reward = s.reward(day);
            ItemStack item = switch (door) {
                case LOCKED -> lang.lore(lang.name(new ItemStack(Material.IRON_DOOR, day), player, "calendar-door-locked", "day", day),
                        player, "calendar-door-locked-lore", "date", LocalDate.of(year, 12, day));
                case READY -> glint(lang.lore(lang.name(new ItemStack(Material.CHEST, day), player, "calendar-door-ready", "day", day), player, "calendar-door-ready-lore"));
                case OPENED -> lang.lore(lang.name(new ItemStack(reward.material()), player, "calendar-door-opened", "day", day),
                        player, "calendar-door-opened-lore", "amount", reward.amount(), "item", Component.translatable(core.compat().platform().translationKey(reward.material())));
                case MISSED -> lang.lore(lang.name(new ItemStack(Material.GRAY_STAINED_GLASS_PANE, day), player, "calendar-door-missed", "day", day), player, "calendar-door-missed-lore");
            };
            inventory.setItem(LAYOUT[day - 1], item);
        }
        if (AdventCalendar.waiting(today, opened, s.catchUp()) > 1) inventory.setItem(48, lang.name(new ItemStack(Material.CHEST), player, "calendar-all"));
        inventory.setItem(45, lang.name(new ItemStack(Material.COMPASS), player, "menu-hub"));
        inventory.setItem(52, lang.name(new ItemStack(Material.BARRIER), player, "menu-close"));
        inventory.setItem(INFO_SLOT, lang.lore(lang.name(new ItemStack(Material.CLOCK), player, "calendar-info", "date", today),
                player, "calendar-info-lore", "opened", opened.size(), "doors", AdventCalendar.DOORS, "waiting", AdventCalendar.waiting(today, opened, s.catchUp())));
        int pending = plugin.faulted() ? 0 : plugin.gifts().pending(player.getUniqueId());
        inventory.setItem(GIFTS_SLOT, lang.lore(lang.name(new ItemStack(pending > 0 ? Material.CHEST_MINECART : Material.MINECART), player, "calendar-gifts", "pending", pending), player, "calendar-gifts-lore"));
    }

    /** Credits the door's gift (stable ID, so it can never be doubled) and delivers it right away. Internal, not API. */
    public void openDoor(Player player, int day) {
        if (!player.isOnline()) return;
        var lang = plugin.lang();
        var s = plugin.calendarSettings();
        if (plugin.faulted()) {
            lang.send(player, "faulted");
            return;
        }
        if (!s.enabled() || !player.hasPermission(PERMISSION)) return;
        LocalDate today = today(player);
        int year = today.getYear();
        Door door = AdventCalendar.state(day, today, opened(player, year).contains(day), s.catchUp());
        if (door == Door.LOCKED) lang.send(player, "calendar-door-locked-click", "day", day, "date", LocalDate.of(year, 12, day));
        if (door != Door.READY) return;
        AdventCalendar.Reward reward = s.reward(day);
        try {
            creditDoor(player, year, day, reward);
            if (plugin.faulted()) {
                lang.send(player, "faulted");
                return;
            }
            switch (plugin.gifts().claim(player)) {
                case DELIVERED -> {
                    lang.send(player, "calendar-opened", "day", day, "amount", reward.amount(), "item", Component.translatable(core.compat().platform().translationKey(reward.material())));
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
                }
                case BUSY -> lang.send(player, "gift-busy");
                case FULL, EMPTY -> lang.send(player, "calendar-kept", "day", day);
                case RECOVERY_REQUIRED -> lang.send(player, "gift-recovery");
            }
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            lang.send(player, "faulted");
        }
    }

    private void creditDoor(Player player, int year, int day, AdventCalendar.Reward reward) {
        UUID id = player.getUniqueId();
        plugin.gifts().credit(id, AdventCalendar.giftId(year, day), new ItemStack(reward.material(), reward.amount()));
        plugin.calendarStore().open(id, year, day);
        if (plugin.missions() != null) plugin.missions().contribute(player, CommunityMissions.Objective.ADVENT_DOOR);
    }

    /** Internal, not API. */
    public void openAll(Player player) {
        var settings = plugin.calendarSettings();
        if (!player.isOnline() || plugin.faulted() || !settings.enabled() || !player.hasPermission(PERMISSION)) return;
        LocalDate today = today(player);
        Set<Integer> opened = opened(player, today.getYear());
        int count = 0;
        try {
            for (int day = 1; day <= AdventCalendar.DOORS; day++) {
                if (AdventCalendar.state(day, today, opened.contains(day), settings.catchUp()) != Door.READY) continue;
                creditDoor(player, today.getYear(), day, settings.reward(day));
                if (plugin.faulted()) { plugin.lang().send(player, "faulted"); return; }
                count++;
            }
            if (count == 0) return;
            var result = Vystorm.vystorm_core.item.RewardPouch.ClaimResult.EMPTY;
            boolean delivered = false;
            for (int i = 0; i < count; i++) {
                result = plugin.gifts().claim(player);
                if (result != Vystorm.vystorm_core.item.RewardPouch.ClaimResult.DELIVERED) break;
                delivered = true;
            }
            if (delivered) player.playSound(player.getLocation(), "minecraft:entity.player.levelup", 0.6f, 1.4f);
            plugin.lang().send(player, "calendar-batch", "count", count);
            switch (result) {
                case RECOVERY_REQUIRED -> plugin.lang().send(player, "gift-recovery");
                case BUSY -> plugin.lang().send(player, "gift-busy");
                case FULL -> plugin.lang().send(player, "full");
                default -> { }
            }
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            plugin.lang().send(player, "faulted");
        }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerThreads.later(plugin, player, 60, () -> {
            if (player.isOnline()) visit(player);
        });
    }

    @EventHandler public void changedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event) { visit(event.getPlayer()); }
    private void visit(Player player) {
        plugin.holidayVisit(player);
        remind(player);
    }

    /** Clickable chat hint a moment after joining while doors are waiting. */
    void remind(Player player) {
        var s = plugin.calendarSettings();
        if (!s.enabled() || !s.joinReminder() || plugin.faulted() || !player.hasPermission(PERMISSION)) return;
        if (!plugin.settings().includes(player.getWorld())) return;
        LocalDate today = today();
        int waiting = AdventCalendar.waiting(today, plugin.calendarStore().opened(player.getUniqueId(), today.getYear()), s.catchUp());
        if (waiting == 0) return;
        var prefs = core.settings().prefs();
        if (prefs.number(plugin.owner(), player, "calendar-muted-year", 0) == today.getYear()
                || today.toString().equals(prefs.text(plugin.owner(), player, "calendar-reminded", ""))) return;
        prefs.setText(plugin.owner(), player, "calendar-reminded", today.toString());
        var lang = plugin.lang();
        core.compat().platform().sendMessage(player, lang.component(player, "calendar-reminder", "count", waiting).append(Component.space())
                .append(core.message().chat().button(lang.ref("calendar-open-button"), lang.ref("calendar-open-hover"), p -> open(p)))
                .append(Component.space()).append(core.message().chat().button(lang.ref("calendar-dismiss"), lang.ref("calendar-dismiss"),
                        p -> prefs.setNumber(plugin.owner(), p, "calendar-muted-year", today.getYear()))));
    }

    private static ItemStack blank(Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setHideTooltip(true);
        item.setItemMeta(meta);
        return item;
    }
    private static ItemStack glint(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta);
        return item;
    }
}
