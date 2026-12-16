package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSwitches;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockGrowEvent;

/**
 * Winter crops (wave 3 wish): field crops under the open sky grow slower in winter. At the peak of winter only
 * {@code crops.growth-at-peak} of the growth steps happen (default 0.5, half as fast); a milder winter slows them less.
 * Under any roof, glass included, and in the thaw nothing changes, so greenhouses keep working. Bone meal is
 * not touched (it is a player's choice, not natural growth).
 */
public final class WinterCrops {
    /** Plants that are field crops; trees, grass, vines and the Nether are not slowed. */
    static final Set<String> CROPS = Set.of("WHEAT", "CARROTS", "POTATOES", "BEETROOTS", "MELON_STEM", "PUMPKIN_STEM",
            "ATTACHED_MELON_STEM", "ATTACHED_PUMPKIN_STEM", "MELON", "PUMPKIN", "SWEET_BERRY_BUSH", "TORCHFLOWER_CROP",
            "PITCHER_CROP", "SUGAR_CANE", "CACTUS", "BAMBOO", "COCOA");

    private final WinterPlugin plugin;
    private long slowed;

    public WinterCrops(WinterPlugin plugin) { this.plugin = plugin; }

    /** Growth steps held back since the start (status and proof). */
    public long slowed() { return slowed; }

    /** Stage ADJUST: holds back a growth step now and then. */
    public void grow(BlockGrowEvent event) {
        if (!plugin.switches().on(WinterSwitches.Feature.WINTER_CROPS)) return;
        Block block = event.getBlock();
        // Crops age in place; melons, pumpkins, cane and cactus grow into the air block next to or above the plant.
        Material plant = block.getType().isAir() ? event.getNewState().getType() : block.getType();
        if (!CROPS.contains(plant.name())) return;
        if (block.getWorld() == null || !plugin.controls(block.getWorld())) return;
        // Open sky: nothing solid above (glass counts as a roof here although it lets the sky light through)
        if (block.getY() < block.getWorld().getHighestBlockYAt(block.getX(), block.getZ())) return;
        if (plugin.settings().excludedBiomes().contains(BiomeKeys.key(block.getBiome()))) return;
        var here = plugin.localAt(block.getLocation());
        if (!here.winter() || "THAW".equals(here.phase()) || "OFF".equals(here.phase())) return;
        double atPeak = Math.clamp(plugin.runtimeConfig().getDouble("crops.growth-at-peak", 0.5), 0, 1);
        if (held(here.intensity(), atPeak, ThreadLocalRandom.current().nextDouble())) {
            event.setCancelled(true);
            slowed++;
        }
    }

    /**
     * Pure: whether this growth step waits. At full winter strength (1) a step goes through with the chance
     * {@code atPeak}; at strength 0 always; in between linearly.
     */
    static boolean held(double intensity, double atPeak, double roll) {
        double strength = Math.clamp(intensity, 0, 1);
        double grows = 1 - strength * (1 - Math.clamp(atPeak, 0, 1));
        return roll >= grows;
    }
}
