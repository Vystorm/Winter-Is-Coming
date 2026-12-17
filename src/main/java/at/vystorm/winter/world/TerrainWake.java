package at.vystorm.winter.world;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;

/** Wakes settled chunks again when the world changes near them (a block changed, water or ice next to it, a season spot moved): the reach of each pass and the chunks it covers. Server thread only. */
final class TerrainWake {
    private final WinterTerrain t;

    TerrainWake(WinterTerrain t) { this.t = t; }

    // ---- done chunks (1.30.0) ------------------------------------------------------------------------------------------
    /** Chunks around a shore cell whose frost can depend on it: the longest shore search, rounded up, plus one. */
    int frostReach() {
        var s = t.plugin.settings();
        return s == null ? 1 : (Math.max(s.oceanRadius(), s.inlandRadius()) + 15) / 16 + 1;
    }

    /**
     * Blocks around a changed block whose snow target can see it: ramps ({@link SnowDepth#RAMP_DISTANCE}), the smooth
     * cover's terrain term (8 / 1.5 blocks) and, with wind-blown snow, the rays' reach.
     */
    int snowReach() {
        int reach = Math.max(SnowDepth.RAMP_DISTANCE, 6);
        var s = t.plugin.settings();
        if (s != null && t.windOn(s)) reach = Math.max(reach, WindRay.horizontalReach(s.windBlown().wind()) + 2);
        return reach;
    }

    /** Wakes the snow of every chunk within {@code snowRadius} and the frost within {@code frostRadius} chunks (square); negative = none. */
    void wakeAround(UUID world, int cx, int cz, int snowRadius, int frostRadius) {
        if (!t.rounds.settling()) return;
        int r = Math.max(snowRadius, frostRadius);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            WinterTerrain.ChunkKey key = new WinterTerrain.ChunkKey(world, cx + dx, cz + dz);
            if (Math.abs(dx) <= snowRadius && Math.abs(dz) <= snowRadius) t.rounds.wake(key);
            if (Math.abs(dx) <= frostRadius && Math.abs(dz) <= frostRadius) t.frostRounds.wake(key);
        }
    }

    /** Wakes the snow of the chunks whose columns lie within {@code reach} blocks of x/z. */
    void wakeSnowNear(UUID world, int x, int z, int reach) {
        if (!t.rounds.settling()) return;
        int[] span = WinterTerrain.chunkSpan(x, z, reach);
        for (int cx = span[0]; cx <= span[1]; cx++) for (int cz = span[2]; cz <= span[3]; cz++) t.rounds.wake(new WinterTerrain.ChunkKey(world, cx, cz));
    }

    /**
     * A block changed outside the terrain pass (players, explosions, pistons, fluids, growth; 1.30.0): its chunk and the
     * neighbours whose snow can see it get work again; when the block is, or becomes, water or ice or lies next to
     * water, every chunk within the longest shore search gets frost work as well, otherwise the frost of its own chunk.
     * @param after the block's material afterwards, null when not known
     */
    public void changed(Block b, Material after) {
        // Without done chunks (max-millis-per-tick: 0) nothing needs waking: the walk of 1.29 visits every chunk anyway.
        if (!t.rounds.settling()) return;
        World world = b.getWorld();
        if (world == null) return;
        UUID id = world.getUID();
        int x = b.getX(), z = b.getZ();
        wakeSnowNear(id, x, z, snowReach());
        var s = t.plugin.settings();
        boolean water = s != null && s.frost()
                && (waterOrIce(b.getType()) || after != null && waterOrIce(after) || nextToWater(world, x, b.getY(), z));
        t.wakeAround(id, x >> 4, z >> 4, -1, water ? t.frostReach() : 0);
    }

    private static boolean waterOrIce(Material m) {
        return m == Material.WATER || DeepFreeze.isIce(m);
    }

    /** Water or ice beside this block at its height or one or two above (a shore cell needs two shore blocks below it). */
    private static boolean nextToWater(World world, int x, int y, int z) {
        for (int dy = 0; dy <= 2; dy++) for (int[] d : new int[][]{{1, 0},{-1, 0},{0, 1},{0, -1}}) {
            int nx = x + d[0], nz = z + d[1], ny = y + dy;
            if (ny >= world.getMaxHeight() || !world.isChunkLoaded(nx >> 4, nz >> 4)) continue;
            if (waterOrIce(world.getBlockAt(nx, ny, nz).getType())) return true;
        }
        return false;
    }
}
