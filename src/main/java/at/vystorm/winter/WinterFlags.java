package at.vystorm.winter;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.region.AreaFlag;
import java.util.EnumMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;

public interface WinterFlags {
    enum Key {
        COLD("cold"), STORMS("storms"), SLEDDING("sledding"), SNOWBALL_FIGHT("snowball-fight"),
        BUILD_HALO("build-halo"), LAMPS("lamps");

        final String id;
        Key(String id) { this.id = id; }
    }

    WinterFlags NONE = (key, player, at, tell) -> true;

    boolean allowed(Key key, Player player, Location at, boolean tell);

    static WinterFlags register(boolean supported, WinterPlugin plugin, API core) {
        return supported ? new Registered(plugin, core) : NONE;
    }

    final class Registered implements WinterFlags {
        private final EnumMap<Key, AreaFlag> flags = new EnumMap<>(Key.class);

        private Registered(WinterPlugin plugin, API core) {
            var registry = core.area().flags();
            for (Key key : Key.values()) {
                var kind = switch (key) {
                    case STORMS, LAMPS -> AreaFlag.Kind.WORLD;
                    default -> AreaFlag.Kind.PLAYER;
                };
                String label = "area-flag." + key.id;
                flags.put(key, registry.register(plugin.owner(), key.id, kind, plugin.lang().ref(label), plugin.lang().ref(label + "-desc")));
            }
        }

        public boolean allowed(Key key, Player player, Location at, boolean tell) {
            AreaFlag flag = flags.get(key);
            if (key == Key.STORMS || key == Key.LAMPS) return flag.allowed(at);
            return tell ? flag.allowedOrTell(player, at) : flag.allowed(player, at);
        }
    }
}
