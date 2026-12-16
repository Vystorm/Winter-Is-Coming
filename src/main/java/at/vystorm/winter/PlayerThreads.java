package at.vystorm.winter;

import Vystorm.vystorm_core.schedule.TaskGroup;
import org.bukkit.entity.Player;

/**
 * Hands per-player work to the player's own thread (Folia, since 1.36.0). On Paper, Purpur and Spigot the work runs on
 * the main thread, as before. Without a task group (tests that build the plugin by hand or mock it) it runs at once.
 */
public final class PlayerThreads {
    private PlayerThreads() {}

    /** Runs {@code work} for {@code player} at once when the current thread owns him, otherwise on his next tick. */
    public static void run(WinterPlugin plugin, Player player, Runnable work) {
        TaskGroup tasks = plugin == null ? null : plugin.tasks();
        if (tasks == null) work.run();
        else tasks.runFor(player, work);
    }

    /** Runs {@code work} on the next tick of the player's thread (from a click handler: after the event). */
    public static void next(WinterPlugin plugin, Player player, Runnable work) {
        TaskGroup tasks = plugin == null ? null : plugin.tasks();
        if (tasks == null) work.run();
        else tasks.entity(player, work);
    }

    /** Runs {@code work} after {@code ticks} on the player's thread; not at all when he left first. */
    public static void later(WinterPlugin plugin, Player player, long ticks, Runnable work) {
        TaskGroup tasks = plugin == null ? null : plugin.tasks();
        if (tasks != null) tasks.entityLater(player, ticks, work);
    }
}
