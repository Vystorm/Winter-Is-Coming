package at.vystorm.winter;

import at.vystorm.winter.menu.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.hub.HubTab;
import org.bukkit.entity.Player;

/** Loaded only on Core versions that provide the menu hub. Internal, not API. */
public final class WinterHub {
    private WinterHub() {}

    /** Internal, not API. */
    public static void register(WinterPlugin plugin, API core, WinterPlayerMenu menu) {
        var lang = plugin.lang();
        core.gui().hub().tab(plugin.owner(), HubTab.localized("winter", p -> lang.component(p, "player-panel-title"),
                50, p -> plugin.isEnabled(), (canvas, player) ->
                        canvas.button(0, 0, lang.component(player, "player-panel-title"), () -> menu.open(player))));
    }

    /** Internal, not API. */
    public static void open(API core, Player player) { core.gui().hub().open(player, null); }
}
