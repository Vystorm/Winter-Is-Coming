package at.vystorm.winter;

import at.vystorm.winter.menu.*;

import static at.vystorm.winter.WinterFlags.Key.SNOWBALL_FIGHT;

import Vystorm.vystorm_core.API;
import at.vystorm.winter.fun.SnowballDuels;
import at.vystorm.winter.fun.SnowballDuels.Challenge;
import at.vystorm.winter.fun.SnowballDuels.Duel;
import at.vystorm.winter.storage.SnowballScores;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Snowball fights in winter worlds: hits on other players count for a seasonal leaderboard and chill the target a
 * little; two players can fight a timed duel (first to N hits). Hits are read from the damage event in Core's stage OBSERVE, so
 * PvP protection that cancels the hit also cancels the point.
 * Internal, not API.
 */
public final class SnowballFight implements Listener, AutoCloseable {
    /** Internal, not API. */
    public static final String PERMISSION = "winter.snowball";
    private static final int TOP = 5;
    private final WinterPlugin plugin;
    private final SnowballScores scores;
    private final API core;
    private final SnowballDuels duels = new SnowballDuels();
    SnowballFight(WinterPlugin plugin, SnowballScores scores, API core) {
        this.plugin = plugin;
        this.core = core;
        this.scores = scores;
    }

    /** Internal, not API. */
    public SnowballScores scores() {
        return scores;
    }
    /** Internal, not API. */
    public SnowballDuels duels() {
        return duels;
    }
    /** Internal, not API. */
    public int season() {
        return plugin.season().seasonYear();
    }

    /** Whether snowball fights count for this player right now. */
    public boolean active(Player player) {
        return blocker(player) == null;
    }

    private String blocker(Player player) {
        if (!player.isOnline()) return "snowball-offline";
        if (!player.hasPermission(PERMISSION)) return "snowball-target-permission";
        if (player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.ADVENTURE) return "snowball-target-mode";
        if (plugin.faulted()) return "faulted";
        if (!plugin.snowballSettings().enabled() || plugin.season().phase().equals("THAW")) return "snowball-paused";
        return plugin.controls(player.getWorld()) ? null : "snowball-duel-world";
    }

    /** Hits are counted through Core's stages in OBSERVE: only a hit that no plugin cancelled counts. */
    void handleDamageEvents(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages) {
        stages.handle(plugin.owner(), EntityDamageByEntityEvent.class, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::hit);
    }

    /** Stage OBSERVE, registered in {@link #handleDamageEvents}. */
    public void hit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Snowball snowball) || !(snowball.getShooter() instanceof Player thrower) || !(event.getEntity() instanceof Player target)) return;
        if (!active(thrower) || !active(target)) return;
        if (!plugin.flags().allowed(SNOWBALL_FIGHT, thrower, thrower.getLocation(), false)
                || !plugin.flags().allowed(SNOWBALL_FIGHT, thrower, target.getLocation(), false)
                || !plugin.flags().allowed(SNOWBALL_FIGHT, target, target.getLocation(), false)) return;
        tick(); // Resolve the deadline before a hit can change the timed result.
        if (!duels.countHit(thrower.getUniqueId(), target.getUniqueId(), System.currentTimeMillis())) return;
        if (!plugin.manualDate()) scores.hit(thrower.getUniqueId(), thrower.getName(), season());
        if (plugin.missions() != null) plugin.missions().contribute(thrower, CommunityMissions.Objective.SNOWBALL_HIT);
        if (plugin.coldLoop() != null) plugin.coldLoop().chill(target, plugin.snowballSettings().chill());
        var lang = plugin.lang();
        Optional<Duel> duel = duels.hitInDuel(thrower.getUniqueId(), target.getUniqueId());
        if (duel.isEmpty()) {
            lang.actionBar(thrower, "snowball-hit", "hits", scores.row(thrower.getUniqueId(), season()).hits());
            return;
        }
        Duel d = duel.get();
        if (d.end() == null) {
            lang.actionBar(thrower, "snowball-duel-point", "you", d.score(thrower.getUniqueId()), "them", d.score(target.getUniqueId()), "player", target.getName());
            lang.actionBar(target, "snowball-duel-score", "you", d.score(target.getUniqueId()), "them", d.score(thrower.getUniqueId()), "player", thrower.getName());
            thrower.playSound(thrower.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.5f, 1.6f);
        }
        else finish(d);
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        tick();
        duels.leave(event.getPlayer().getUniqueId()).ifPresent(this::finish);
    }

    /** Runs every second: ends duels whose time is up. */
    void tick() {
        long now = System.currentTimeMillis();
        nextInvite.values().removeIf(until -> now >= until);
        for (Duel duel : duels.expire(now)) finish(duel);
    }

    @EventHandler public void changedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        duels.duelOf(event.getPlayer().getUniqueId()).ifPresent(this::cancel);
    }

    private void cancel(Duel duel) {
        duels.cancel(duel);
        for (UUID id : List.of(duel.first(), duel.second())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) plugin.lang().send(player, "duel-cancelled");
        }
    }

    void disableDuels() {
        for (Duel duel : duels.activeDuels()) cancel(duel);
        duels.clear();
    }

    /** Announces the result to both duelists and counts the win. */
    private void finish(Duel duel) {
        for (UUID id : List.of(duel.first(), duel.second())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && !plugin.flags().allowed(SNOWBALL_FIGHT, player, player.getLocation(), false)) return;
        }
        var lang = plugin.lang();
        UUID winner = duel.winner();
        String first = name(duel.first()), second = name(duel.second());
        if (winner != null && !plugin.manualDate()) scores.win(winner, name(winner), season());
        for (UUID id : List.of(duel.first(), duel.second())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            UUID other = duel.opponent(id);
            String score = duel.score(id) + ":" + duel.score(other);
            if (winner == null) lang.send(player, "snowball-duel-draw", "player", name(other), "score", score);
            else if (duel.end() == SnowballDuels.End.SURRENDER) lang.send(player, winner.equals(id) ? "snowball-surrender-won" : "snowball-surrender-lost", "player", name(other));
            else if (duel.end() == SnowballDuels.End.FORFEIT) lang.send(player, "snowball-duel-forfeit", "player", name(other));
            else if (winner.equals(id)) {
                lang.send(player, "snowball-duel-won", "player", name(other), "score", score);
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
            } else lang.send(player, "snowball-duel-lost", "player", name(other), "score", score);
        }
        plugin.getLogger().fine("Snowball duel " + first + " vs " + second + " ended: " + duel.end());
    }

    /** Challenge (or accept the challenge of) another player; used by /winter duel, the chat button and the player menu. Internal, not API. */
    public void challenge(Player from, Player to) { challenge(from, to, null); }

    void invitations(Player player) {
        var prefs = core.settings().prefs();
        boolean mute = !prefs.bool(plugin.owner(), player, "mute-duels", false);
        prefs.setBool(plugin.owner(), player, "mute-duels", mute);
        plugin.lang().send(player, mute ? "duel-muted" : "duel-unmuted");
    }

    private void challenge(Player from, Player to, Long invitation) {
        var lang = plugin.lang();
        var s = plugin.snowballSettings();
        if (plugin.duelsRefused(from)) return;
        if (!from.hasPermission(PERMISSION)) {
            lang.send(from, "snowball-denied");
            return;
        }
        if (!to.isOnline()) {
            lang.send(from, "snowball-offline");
            return;
        }
        Player blocked = from;
        String reason = blocker(from);
        if (reason == null) {
            blocked = to;
            reason = blocker(to);
        }
        if (reason != null) {
            lang.send(from, reason, "player", blocked.getName());
            return;
        }
        if (!plugin.flags().allowed(SNOWBALL_FIGHT, from, from.getLocation(), true)
                || !plugin.flags().allowed(SNOWBALL_FIGHT, to, to.getLocation(), false)) return;
        long now = System.currentTimeMillis();
        UUID sender = from.getUniqueId(), recipient = to.getUniqueId();
        if (invitation != null && !duels.current(recipient, sender, invitation, now)) {
            lang.send(from, "duel-expired");
            return;
        }
        if (!Objects.equals(from.getWorld(), to.getWorld())) {
            lang.send(from, "snowball-duel-world", "player", to.getName());
            return;
        }
        if (duels.waiting(recipient, sender, now)) {
            boolean ready = true;
            for (Player p : List.of(from, to)) {
                int slots = missingSlots(p, s.duelSnowballs());
                if (slots > 0) { lang.send(p, "duel-space", "slots", slots); ready = false; }
            }
            if (!ready) return;
        } else if (!duels.waiting(sender, recipient, now) && (core.settings().prefs().bool(plugin.owner(), to, "mute-duels", false)
                || now < nextInvite.getOrDefault(recipient, 0L))) {
            lang.send(from, "duel-unavailable");
            return;
        }
        Challenge result = duels.challenge(sender, recipient, now, s.duelHits(), s.duelSeconds() * 1000L);
        switch (result) {
            case SELF -> lang.send(from, "snowball-duel-self");
            case BUSY -> lang.send(from, "snowball-duel-busy");
            case PENDING -> lang.send(from, "snowball-duel-pending", "player", to.getName());
            case SENT -> {
                lang.send(from, "snowball-duel-sent", "player", to.getName(), "seconds", SnowballDuels.CHALLENGE_MILLIS / 1000);
                Component invite = lang.component(to, "snowball-duel-invite", "player", from.getName(), "hits", s.duelHits());
                UUID challenger = from.getUniqueId();
                long expires = now + SnowballDuels.CHALLENGE_MILLIS;
                nextInvite.put(recipient, expires);
                invite = invite.append(Component.space()).append(core.message().chat().button(lang.ref("snowball-accept-button"), lang.ref("snowball-accept-hover"), PERMISSION, p -> {
                    Player back = Bukkit.getPlayer(challenger);
                    if (back == null) lang.send(p, "snowball-offline");
                    else challenge(p, back, expires);
                }));
                invite = invite.append(Component.space()).append(core.message().chat().button(lang.ref("duel-decline"), lang.ref("duel-decline"), PERMISSION,
                        p -> duels.decline(challenger, p.getUniqueId(), expires)));
                invite = invite.append(Component.space()).append(core.message().chat().button(lang.ref("duel-mute"), lang.ref("duel-mute"), PERMISSION, p -> {
                    duels.decline(challenger, p.getUniqueId(), expires);
                    core.settings().prefs().setBool(plugin.owner(), p, "mute-duels", true);
                    lang.send(p, "duel-muted");
                }));
                core.compat().platform().sendMessage(to, invite);
                to.playSound(to.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.2f);
            }
            case STARTED -> {
                for (Player player : List.of(from, to)) {
                    lang.send(player, "snowball-duel-start", "player", (player == from ? to : from).getName(), "hits", s.duelHits(), "seconds", s.duelSeconds());
                    topUp(player, s.duelSnowballs());
                    player.playSound(player.getLocation(), Sound.EVENT_RAID_HORN, 0.4f, 1.5f);
                }
            }
        }
    }

    /** Allow leaving even if fights were disabled or the player moved out of winter. */
    void surrender(Player player) {
        if (!player.hasPermission(PERMISSION)) {
            plugin.lang().send(player, "snowball-denied");
            return;
        }
        duels.surrender(player.getUniqueId(), System.currentTimeMillis()).ifPresentOrElse(this::finish,
                () -> plugin.lang().send(player, "snowball-no-duel"));
    }

    /** Fills the inventory up to the configured number of snowballs; never drops anything. */
    private final Map<UUID, Long> nextInvite = new java.util.concurrent.ConcurrentHashMap<>();

    private static int missingSlots(Player player, int wanted) {
        if (wanted == 0) return 0;
        int capacity = 0, stack = Material.SNOWBALL.getMaxStackSize();
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null || item.getType().isAir()) capacity += stack;
            else if (item.getType() == Material.SNOWBALL)
                capacity += item.hasItemMeta() ? item.getAmount() : Math.max(item.getAmount(), stack);
        }
        return Math.ceilDiv(Math.max(0, wanted - capacity), stack);
    }

    private static void topUp(Player player, int wanted) {
        if (wanted <= 0) return;
        int have = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) if (item != null && item.getType() == Material.SNOWBALL) have += item.getAmount();
        if (have < wanted) player.getInventory().addItem(new ItemStack(Material.SNOWBALL, wanted - have));
    }

    /** /winter snowball: own score and the season's best players. */
    void stats(Player player) {
        var lang = plugin.lang();
        if (!plugin.snowballSettings().enabled()) {
            lang.send(player, WinterSwitches.OFF_MESSAGE);
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            lang.send(player, "snowball-denied");
            return;
        }
        int season = season();
        SnowballScores.Row own = scores.row(player.getUniqueId(), season);
        lang.send(player, "snowball-stats", "hits", own.hits(), "wins", own.wins(), "rank", rankText(player, season));
        List<SnowballScores.Row> top = scores.top(TOP, season);
        if (top.isEmpty()) {
            lang.send(player, "snowball-top-empty");
            return;
        }
        lang.send(player, "snowball-top-header", "season", season);
        for (int i = 0; i < top.size(); i++) lang.send(player, "snowball-top-line", "rank", i + 1, "name", top.get(i).name(), "hits", top.get(i).hits(), "wins", top.get(i).wins());
        duels.duelOf(player.getUniqueId()).ifPresent(d -> lang.send(player, "snowball-duel-running", "player", name(d.opponent(player.getUniqueId())),
                "you", d.score(player.getUniqueId()), "them", d.score(d.opponent(player.getUniqueId())),
                "seconds", Math.max(0, (d.endsAt() - System.currentTimeMillis()) / 1000)));
    }

    private String rankText(Player player, int season) {
        int rank = scores.rank(player.getUniqueId(), season);
        return rank == 0 ? "-" : "#" + rank;
    }

    /** Shift-right-click player menu entry. */
    void registerPlayerMenu() {
        SnowballMenuEntry.register(plugin, core.gui().playerMenu(), this);
    }

    void save() {
        try {
            scores.saveIfDirty();
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
        }
    }

    private static String name(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        String offline = Bukkit.getOfflinePlayer(id).getName();
        return offline == null ? id.toString().substring(0, 8) : offline;
    }

    @Override public void close() {
        save();
        duels.clear();
    }
}
