package at.vystorm.winter.world;

import org.bukkit.Keyed;

final class BiomeKeys {
    private BiomeKeys(){ }
    static String path(String key) { return key.substring(key.indexOf(':') + 1); }
    static String key(Keyed biome){
        // Biome changed from enum to interface; Keyed is stable on both APIs.
        return at.vystorm.winter.WinterSettings.biomeKey(biome.getKey().toString());
    }
}
