package at.vystorm.winter;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.hub.HubTab;
import org.bukkit.entity.Player;

/** Loaded only on Core versions that provide the menu hub. */
final class WinterHub {
    private WinterHub() {}

    static void register(WinterPlugin plugin, API core, WinterPlayerMenu menu) {
        var lang = plugin.lang();
        core.gui().hub().tab(plugin.owner(), HubTab.localized("winter", p -> lang.component(p, "player-panel-title"),
                50, p -> plugin.isEnabled(), (canvas, player) ->
                        canvas.button(0, 0, lang.component(player, "player-panel-title"), () -> menu.open(player))));
    }

    static void open(API core, Player player) { core.gui().hub().open(player, null); }
}
