package at.vystorm.winter.world;

import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;

/** Snow-free building (1.28.0): the queued snow-free circles, the cells they cover and the snow kept off blocks placed under it. Server thread only. */
final class TerrainSweep {
    private final WinterTerrain t;

    TerrainSweep(WinterTerrain t) { this.t = t; }

    /** Queues a snow-free circle: the plugin's snow and ice inside go back to the original, nearest first. */
    public void clearCircle(BuildAreas.Clear circle, java.util.function.Consumer<ClearSweep.Done> done) {
        t.sweep.add(circle, done);
    }

    public ClearSweep sweep() {
        return t.sweep;
    }

    /** True when a snow-free building circle covers this column now. */
    boolean buildFree(Block b) {
        BuildAreas areas = t.plugin.buildAreas();
        return areas != null && areas.free(b.getWorld().getUID(), b.getX(), b.getZ());
    }

    /**
     * The plugin's snow carries a block someone put on it (a solid block right above that is not the plugin's): a
     * snow-free circle leaves it for the thaw, so a build made on snow before 1.28.0 does not drop by a block now.
     */
    boolean carriesBlock(Block snow) {
        if (snow.getY() + 1 >= snow.getWorld().getMaxHeight()) return false;
        Block above = snow.getRelative(BlockFace.UP);
        Material m = above.getType();
        if (m.isAir() || TerrainCover.smallPlant(m) || m == Material.SNOW && t.owned(above)) return false;
        return m.isSolid();
    }

    ClearSweep.Cells sweepCells(WinterSettings s) {
        return new ClearSweep.Cells() {
            @Override public List<int[]> collect(BuildAreas.Clear circle) {
                List<int[]> out = new ArrayList<>();
                World world = Bukkit.getWorld(circle.world());
                if (world == null) return out;
                long r2 = (long)circle.radius() * circle.radius();
                for (int cx = (circle.x() - circle.radius()) >> 4; cx <= (circle.x() + circle.radius()) >> 4; cx++)
                    for (int cz = (circle.z() - circle.radius()) >> 4; cz <= (circle.z() + circle.radius()) >> 4; cz++) {
                        if (!world.isChunkLoaded(cx, cz)) continue;
                        TrackedBlocks.ChunkId chunk = new TrackedBlocks.ChunkId(circle.world(), cx, cz);
                        int n = t.journal.count(chunk);
                        // nextActive wraps round: the walk ends when it comes back to an earlier index
                        for (int i = t.journal.nextActive(chunk, 0), last = -1; i > last; last = i, i = i + 1 >= n ? -1 : t.journal.nextActive(chunk, i + 1)) {
                            Key k = t.journal.keyAt(chunk, i);
                            if (k == null) break;
                            long dx = k.x() - circle.x(), dz = k.z() - circle.z();
                            if (dx * dx + dz * dz <= r2) out.add(new int[]{k.x(), k.y(), k.z()});
                        }
                    }
                return out;
            }
            @Override public ClearSweep.Visit visit(UUID id, int x, int y, int z) {
                World world = Bukkit.getWorld(id);
                if (world == null || !world.isChunkLoaded(x >> 4, z >> 4)) return ClearSweep.Visit.DONE;
                Block block = world.getBlockAt(x, y, z);
                Key key = WinterTerrain.key(block);
                var entry = t.journal.get(key);
                if (entry == null || entry.released() || !buildFree(block)) return ClearSweep.Visit.DONE;
                String current = block.getBlockData().getAsString();
                if (current.equals(entry.original()) || !entry.accepts(current)) return t.reconcile(block, s, true) ? ClearSweep.Visit.CHANGED : ClearSweep.Visit.DONE;
                if (t.busy(key)) return ClearSweep.Visit.WAIT;
                if (block.getType() == Material.SNOW && carriesBlock(block)) return ClearSweep.Visit.DONE;
                return t.reconcile(block, s, true) ? ClearSweep.Visit.CHANGED : ClearSweep.Visit.WAIT;
            }
        };
    }

    /**
     * A player placed a block (1.28.0, {@code build-mode.under-blocks.enabled}): the plugin's snow (or one ice block)
     * right under it is given up, so it stays under the block through the thaw and the block never ends up floating one
     * block above the ground. Returns the positions given up.
     */
    public int keepUnder(Block placed) {
        int kept = 0;
        Block below = placed;
        for (int i = 0; i <= SnowDepth.MAX_BLOCKS && below.getY() > below.getWorld().getMinHeight(); i++) {
            below = below.getRelative(BlockFace.DOWN);
            Material m = below.getType();
            if (m != Material.SNOW && !DeepFreeze.isIce(m) || !t.owned(below)) break;
            t.release(below);
            kept++;
            if (DeepFreeze.isIce(m)) break;
        }
        return kept;
    }
}
