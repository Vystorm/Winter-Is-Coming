package at.vystorm.winter.world;

import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;

/** Minecraft 26.4 content of the terrain pass (1.34.0): icicles under snowy ledges, brittle ice, fresh ice and dripping. Server thread only. */
final class TerrainIcicles {
    private final WinterTerrain t;

    TerrainIcicles(WinterTerrain t) { this.t = t; }

    // ---- Minecraft 26.4 content (1.34.0) -----------------------------------------------------------------------------
    /** Brittle ice stages: the server has brittle ice and frost.brittle-ice.enabled is on. */
    boolean brittleOn() {
        return DeepFreeze.brittleIce() != null && t.plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.BRITTLE_ICE);
    }

    /** Icicles: the server has them, snow.icicles.enabled is on and wind-blown snow is on (they hang over its drifts). */
    boolean iciclesOn(WinterSettings s) {
        return DeepFreeze.icicle() != null && t.plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.ICICLES) && t.windOn(s);
    }

    /** What the frost writes on still water: brittle ice first where the server has it (1.34.0), ice otherwise. */
    String freshIce() {
        return t.brittleOn() ? DeepFreeze.BRITTLE_ICE_DATA : DeepFreeze.ICE_DATA;
    }

    boolean toStage(Block block, TrackedBlocks.Entry entry, IceStages.Stage stage) {
        return switch (stage) {
            case WATER -> t.edit(block, entry.original(), false);
            case BRITTLE -> DeepFreeze.brittleIce() == null ? t.edit(block, entry.original(), false) : t.edit(block, DeepFreeze.BRITTLE_ICE_DATA, false);
            case ICE -> t.edit(block, DeepFreeze.ICE_DATA, false);
        };
    }

    /**
     * One visit of an icicle segment of the plugin. It melts (lowest segment first, so nothing hangs in the air) when the
     * winter here is below {@code snow.icicles.min-strength}, the switch is off, the place became protected, or the
     * wind-blown snow under it is gone (a porch that was closed). While the thaw runs it drips.
     */
    boolean icicleVisit(Block block, TrackedBlocks.Entry entry, at.vystorm.winter.season.SeasonRules.Local here,
                                double intensity, boolean restricted, boolean hold) {
        if (hold && !restricted) return false;
        Block below = block.getRelative(BlockFace.DOWN);
        boolean lowest = !(DeepFreeze.isIcicle(below.getType()) && t.owned(below));
        boolean melting = restricted || intensity < t.plugin.deepFreeze().icicleMinIntensity() || intensity <= 0 || !snowUnder(block);
        if (!melting) {
            if (lowest && "THAW".equals(here.phase())) drip(block, false);
            return false;
        }
        if (!lowest) return false;
        drip(block, true);
        return t.edit(block, entry.original(), false);
    }

    /** The plugin's snow lies on the ground under this icicle (the drift it belongs to). */
    private boolean snowUnder(Block icicle) {
        Block cell = icicle;
        for (int i = 0; i < 32 && cell.getY() > cell.getWorld().getMinHeight(); i++) {
            cell = cell.getRelative(BlockFace.DOWN);
            Material m = cell.getType();
            if (DeepFreeze.isIcicle(m) || m.isAir()) continue;
            return m == Material.SNOW && t.owned(cell);
        }
        return false;
    }

    /** Melt water dripping from an icicle tip: vanilla particles and vanilla's dripstone drip sound, no chat. */
    private static void drip(Block tip, boolean melted) {
        Location at = tip.getLocation().add(0.5, melted ? 0.4 : 0.05, 0.5);
        World world = tip.getWorld();
        world.spawnParticle(melted ? Particle.FALLING_WATER : Particle.DRIPPING_WATER, at, melted ? 6 : 2, 0.12, 0.1, 0.12, 0);
        world.playSound(at, "minecraft:block.pointed_dripstone.drip_water", SoundCategory.BLOCKS, melted ? 0.6f : 0.3f, 1.0f);
    }

    /**
     * Grows the icicle of a roof-edge cell over wind-blown snow by one segment (1.34.0). Only the first sheltered cell
     * behind the roof's edge ({@link Shelter#under} 0) with the plugin's snow on it, only some of them
     * ({@link Icicles#chosen}), only under a solid roof face, never next to a light (vanilla melts icicles at block light
     * 5), always with room to walk under it, and with the same form event, records, budgets and protection as the snow.
     */
    boolean icicle(World world, ShelterView view, int x, int y, int z, WinterSettings s, double intensity) {
        if (!t.iciclesOn(s)) return false;
        DeepFreeze.Settings d = t.plugin.deepFreeze();
        if (intensity < d.icicleMinIntensity() || !Icicles.chosen(x, y, z, d.icicleShare())) return false;
        if (Shelter.under(view, x, y, z, s.windBlown().wind()) != 0) return false;
        int roof = Integer.MIN_VALUE, gap = 0;   // y can be negative: no sentinel inside the world
        for (int cy = y + 1; cy <= y + s.windBlown().maxHeight() + 1 && cy < world.getMaxHeight(); cy++) {
            Block cell = world.getBlockAt(x, cy, z);
            Material m = cell.getType();
            if (m.isAir() || DeepFreeze.isIcicle(m) && t.owned(cell)) { gap++; continue; }
            roof = cy;
            break;
        }
        if (roof == Integer.MIN_VALUE) return false;
        if (!world.getBlockAt(x, roof, z).getBlockData().isFaceSturdy(BlockFace.DOWN, BlockSupport.FULL)) return false;
        int length = Icicles.length(x, z, intensity, d.icicleMinIntensity(), d.icicleMaxLength(), gap);
        for (int i = 0; i < length; i++) {
            Block cell = world.getBlockAt(x, roof - 1 - i, z);
            String want = Icicles.data(i, length);
            String now = cell.getBlockData().getAsString();
            if (now.equals(want)) continue;
            boolean ours = DeepFreeze.isIcicle(cell.getType()) && t.owned(cell);
            if (!ours && !cell.getType().isAir()) return false;
            if (!ours && (cell.getLightFromBlocks() >= 5 || !t.allowed(cell.getLocation()))) return false;
            return t.edit(cell, want, !ours);
        }
        return false;
    }

    /** Distance to the nearest ground exactly one block higher than the ground under this snow, 0 if none is close. */
    private int stepDistance(Block root) {
        World world = root.getWorld();
        int ground = root.getY() - 1;
        for (int distance = 1; distance <= SnowDepth.RAMP_DISTANCE; distance++) for (int[] d : new int[][]{{1, 0},{-1, 0},{0, 1},{0, -1}}) {
            int x = root.getX() + d[0] * distance, z = root.getZ() + d[1] * distance;
            if (world.isChunkLoaded(x>>4, z>>4) && groundHeight(world, x, z) == ground + 1) return distance;
        }
        return 0;
    }

    /** Highest ground of a column, ignoring winter snow lying on it. */
    int groundHeight(World world, int x, int z) {
        Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
        for (int i = 0; i < SnowDepth.MAX_BLOCKS && top.getType() == Material.SNOW && top.getY() > world.getMinHeight(); i++) top = top.getRelative(BlockFace.DOWN);
        return top.getY();
    }

    int layers(Block b, WinterSettings s, double intensity) {
        if (intensity <= 0) return 0;
        if (s.terrain().cover() == SnowCover.Mode.SMOOTH) return t.smooth(b, s, intensity, s.terrain().ramps()).layers();
        int base = SnowDepth.target(s.layers(), intensity, b.getX(), b.getZ(), s.driftStrength(), t.edgeFactor(b, s));
        return s.terrain().ramps() ? SnowDepth.withRamp(base, stepDistance(b), intensity) : base;
    }
}
