package at.vystorm.winter.world;

import at.vystorm.winter.WinterSettings;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Snow;

/** The snow cover shape of the terrain pass: smooth cover depth per biome (1.27.0), which grounds and plants take snow, and the per-column sample that lays it. Server thread only. */
final class TerrainCover {
    private final WinterTerrain t;

    TerrainCover(WinterTerrain t) { this.t = t; }

    // ---- smooth cover (1.27.0) -----------------------------------------------------------------------------------------
    /** Biome shares of 4x4 biome cells, per world; cleared when the settings or the world change or it grows large. */
    private final Map<Long, Double> biomeShares = new HashMap<>();

    private UUID biomeWorld;

    private WinterSettings biomeSettings;

    /** The smooth cover of the column whose snow starts at {@code root} ({@link SnowCover#target}). */
    SnowCover.Result smooth(Block root, WinterSettings s, double intensity, boolean ramps) {
        World world = root.getWorld();
        if (!world.getUID().equals(biomeWorld) || biomeSettings != s || biomeShares.size() > 65536) {
            biomeShares.clear();
            biomeWorld = world.getUID();
            biomeSettings = s;
        }
        SnowCover.Ground ground = new SnowCover.Ground() {
            @Override public int height(int x, int z) {
                return world.isChunkLoaded(x >> 4, z >> 4) ? t.icicles().groundHeight(world, x, z) : Integer.MIN_VALUE;
            }
            @Override public boolean room(int x, int y, int z) {
                Block cell = world.getBlockAt(x, y, z);
                Material m = cell.getType();
                return m.isAir() || smallPlant(m) || m == Material.SNOW && t.owned(cell);
            }
            @Override public double biomeShare(int cellX, int cellZ) {
                long key = (long)cellX << 32 ^ (cellZ & 0xFFFFFFFFL);
                Double v = biomeShares.get(key);
                if (v != null) return v;
                int x = cellX * 4 + 2, z = cellZ * 4 + 2;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return Double.NaN;
                Block at = world.getBlockAt(x, Math.min(world.getMaxHeight() - 1, t.icicles().groundHeight(world, x, z) + 1), z);
                String biome = BiomeKeys.key(at.getBiome());
                double share = s.excludedBiomes().contains(biome) ? 0 : s.terrain().biomes().share(BiomeKeys.path(biome), at.getTemperature(), at.getHumidity());
                biomeShares.put(key, share);
                return share;
            }
        };
        return SnowCover.target(ground, root.getX(), root.getZ(), root.getY(),
                new SnowCover.Input(s.layers(), intensity, s.driftStrength(), t.edgeFactor(root, s), ramps, SnowCover.salt(world.getSeed())));
    }

    double edgeFactor(Block root, WinterSettings s) {
        int width = s.transitionBlocks();
        if (width == 0) return 1;
        World world = root.getWorld();
        for (int distance = 1; distance <= width; distance++) for (int[] d : new int[][]{{1, 0},{-1, 0},{0, 1},{0, -1},{1, 1},{1, -1},{-1, 1},{-1, -1}}) {
            int x = root.getX() + d[0] * distance, z = root.getZ() + d[1] * distance;
            if (!world.isChunkLoaded(x>>4, z>>4)) continue;
            Block neighbor = world.getBlockAt(x, root.getY(), z);
            if (!t.allowed(neighbor.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(neighbor.getBiome())))
                return distance / (double)(width + 1);
        }
        return 1;
    }

    /** Single-block plants snow may cover; the original comes back on thaw. By name, so newer plants also work on older servers. */
    public static boolean smallPlant(Material material) {
        return Shelter.SMALL_PLANTS.contains(material.name());
    }

    boolean coveredPlant(Block root) {
        var entry = t.journal.get(WinterTerrain.key(root));
        return entry != null && smallPlant(Bukkit.createBlockData(entry.original()).getMaterial());
    }

    /** Lowest contiguous owned snow position, bounded even after a configuration reduction. */
    Block snowRoot(Block block) {
        Block root = block;
        for (int i = 0; i < SnowDepth.MAX_BLOCKS; i++) {
            if (root.getY() <= root.getWorld().getMinHeight()) return root;
            Block below = root.getRelative(BlockFace.DOWN);
            if (below.getType() != Material.SNOW || !t.owned(below)) return root;
            root = below;
        }
        return null;
    }

    boolean groundSupportsSnow(Block base, WinterSettings s) {
        if (base.getY() + 1 >= base.getWorld().getMaxHeight() || !t.allowed(base.getLocation())
                || base.getType() == Material.SNOW || s.clearMaterials().contains(base.getType())
                || base.getState() instanceof org.bukkit.block.TileState) return false;
        if (base.getBlockData() instanceof org.bukkit.block.data.type.Leaves && !s.treeSnow()) return false;
        // Stairs and bottom slabs stay untouched; the listener keeps this snow from being removed by block updates.
        if (SeasonPlants.overlay(base.getBlockData()) != SeasonPlants.Overlay.NONE) return s.terrain().coverStairsAndSlabs();
        // Vanilla's actual snow-support rule includes leaves and solid top faces, not just occluding cubes.
        return Material.SNOW.createBlockData().isSupported(base.getRelative(BlockFace.UP));
    }

    boolean snowSupportedAt(Block block, WinterSettings s) {
        if (block.getY() <= block.getWorld().getMinHeight()) return false;
        Block below = block.getRelative(BlockFace.DOWN);
        int depth = 0;
        while (below.getType() == Material.SNOW) {
            if (++depth >= SnowDepth.MAX_BLOCKS || !t.owned(below)
                    || ((Snow)below.getBlockData()).getLayers() != 8
                    || below.getY() <= below.getWorld().getMinHeight()) return false;
            below = below.getRelative(BlockFace.DOWN);
        }
        return groundSupportsSnow(below, s);
    }

    boolean sample(Block top, WinterSettings s) {
        if (!t.allowed(top.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(top.getBiome()))) return false;
        double intensity = t.local(top).snowIntensity();
        if (intensity <= 0) return false;
        // Still water belongs to the frost pass (1.24.2).
        if (top.getType() == Material.WATER && s.frost() && ((Levelled)top.getBlockData()).getLevel() == 0) return false;
        if (DeepFreeze.isIce(top.getType()) || top.getY() + 1 >= top.getWorld().getMaxHeight()) return false;
        Block first = top.getType() == Material.SNOW || smallPlant(top.getType()) ? top : top.getRelative(BlockFace.UP);
        if (first.getType() == Material.SNOW && !t.owned(first)) return false;
        Block root = snowRoot(first);
        if (root == null || !snowSupportedAt(root, s) || !s.vegetationSnow() && coveredPlant(root)) return false;
        if (s.terrain().removeTallPlants() && SeasonPlants.tallPlant(root.getType())) {
            // Upper half first; both come back from the journal on thaw, lower half first.
            Block upper = root.getRelative(BlockFace.UP);
            if (SeasonPlants.tallPlant(upper.getType())) return t.edit(upper, "minecraft:air", true);
            return t.edit(root, "minecraft:air", true);
        }
        int total = t.icicles().layers(root, s, intensity);
        for (int offset = 0; offset < SnowDepth.MAX_BLOCKS && root.getY() + offset < root.getWorld().getMaxHeight(); offset++) {
            int target = SnowDepth.atHeight(total, offset);
            if (target == 0) return false;
            Block snow = root.getRelative(0, offset, 0);
            if (!t.allowed(snow.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(snow.getBiome()))) return false;
            int current = 0;
            if (snow.getType() == Material.SNOW) {
                if (!t.owned(snow)) return false;
                current = ((Snow)snow.getBlockData()).getLayers();
            } else if (smallPlant(snow.getType())) {
                if (!s.vegetationSnow() || offset != 0 || !SnowDepth.coversPlant(total)) return false;
            } else if (!snow.getType().isAir()) return false;
            if (current < target) {
                if (!snowSupportedAt(snow, s)) return false;
                Snow data = (Snow)Material.SNOW.createBlockData();
                data.setLayers(smallPlant(snow.getType()) ? SnowDepth.FIRST_LAYERS : current + 1);
                return t.edit(snow, data.getAsString(), true);
            }
            if (current < 8) return false;
        }
        return false;
    }
}
