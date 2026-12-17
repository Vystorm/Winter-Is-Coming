package at.vystorm.winter.world;

import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;

/** Takes the plugin's snow and ice back: after bulk edits, broken or melted blocks and brittle ice, and the icicles that lose their hold. Server thread only. */
final class TerrainClearing {
    private final WinterTerrain t;

    TerrainClearing(WinterTerrain t) { this.t = t; }

    /**
     * A bulk edit wrote cells of one chunk without block events (1.27.0, {@link EditAware}): the same as a player's place
     * or break for each cell ({@link TrackedBlocks#edited}), and a change the plugin planned for one of those cells is
     * dropped. Server thread; nothing is read from the world.
     */
    public void edited(TrackedBlocks.EditedCells cells) {
        // The edited chunk and its neighbours get work again; water may have come or gone (1.30.0).
        t.wakeAround(cells.world(), cells.chunkX(), cells.chunkZ(), 1, t.frostReach());
        dropPlanned(cells);
        try {
            t.journal.edited(cells);
        } catch (RuntimeException failure) {
            t.plugin.storageFailure(failure);
            throw failure;
        }
    }

    private void dropPlanned(TrackedBlocks.EditedCells cells) {
        if (t.batch.isEmpty() && t.inFlight.isEmpty()) return;
        Map<Integer, List<WinterTerrain.Op>> here = null;
        for (List<WinterTerrain.Op> ops : List.of(t.batch, t.inFlight)) for (WinterTerrain.Op op : ops) {
            Key k = op.key;
            if (!k.world().equals(cells.world()) || k.x() >> 4 != cells.chunkX() || k.z() >> 4 != cells.chunkZ()) continue;
            if (here == null) here = new HashMap<>();
            here.computeIfAbsent(k.y() << 8 | (k.z() & 15) << 4 | k.x() & 15, p -> new ArrayList<>(1)).add(op);
        }
        if (here == null) return;
        for (int i = 0, n = cells.size(); i < n; i++) {
            List<WinterTerrain.Op> ops = here.get(cells.y(i) << 8 | (cells.z(i) & 15) << 4 | cells.x(i) & 15);
            if (ops != null) for (WinterTerrain.Op op : ops) op.dropped = true;
        }
        t.batch.removeIf(op -> op.dropped);
    }

    public void clear(Block b) {
        t.changed(b, null);
        // Cancel an in-flight new upper layer too: it may still be AIR and not owned yet.
        t.cancel(k -> k.world().equals(b.getWorld().getUID()) && k.x() == b.getX() && k.z() == b.getZ()
                && k.y() >= b.getY() && k.y() < b.getY() + SnowDepth.MAX_BLOCKS);
        List<Block> column = new ArrayList<>();
        if (!t.owned(b)) return;
        column.add(b);
        if (b.getType() == Material.SNOW) {
            Block cursor = b;
            for (int i = 1; i < SnowDepth.MAX_BLOCKS && cursor.getY() + 1 < cursor.getWorld().getMaxHeight(); i++) {
                cursor = cursor.getRelative(BlockFace.UP);
                if (cursor.getType() != Material.SNOW || !t.owned(cursor)) break;
                column.add(cursor);
            }
        }
        // Remove the top first, durably, so clearing a stack never leaves unsupported owned snow.
        for (int i = column.size() - 1; i >= 0; i--) if (!clearOne(column.get(i))) break;
    }

    /**
     * Brittle ice of the plugin that vanilla would break to air under a mob or player (1.34.0): it becomes the water it was
     * frozen from instead, with vanilla's break sound and particles, so a pond never gets air holes.
     */
    public void breakBrittle(Block b) {
        if (!DeepFreeze.isBrittleIce(b.getType()) || !t.owned(b)) return;
        var data = b.getBlockData();
        t.clear(b);
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        b.getWorld().spawnParticle(Particle.BLOCK, at, 16, 0.3, 0.2, 0.3, 0, data);
        b.getWorld().playSound(at, "minecraft:block.brittle_ice.break", SoundCategory.BLOCKS, 1.0f, 1.0f);
    }

    /** The plugin's icicle chain hanging under this block goes back to air, lowest segment first, without drops (1.34.0). */
    public void clearIciclesBelow(Block above) {
        List<Block> chain = new ArrayList<>();
        Block cell = above;
        for (int i = 0; i < 8 && cell.getY() > cell.getWorld().getMinHeight(); i++) {
            cell = cell.getRelative(BlockFace.DOWN);
            if (!DeepFreeze.isIcicle(cell.getType()) || !t.owned(cell)) break;
            chain.add(cell);
        }
        for (int i = chain.size() - 1; i >= 0; i--) if (!clearOne(chain.get(i))) break;
    }

    /** A neighbour of the plugin's icicle changed: without its roof (or the icicle above) the chain goes back to air. */
    public void icicleSupport(Block icicle) {
        Block up = icicle.getRelative(BlockFace.UP);
        boolean held = DeepFreeze.isIcicle(up.getType()) || up.getBlockData().isFaceSturdy(BlockFace.DOWN, BlockSupport.FULL);
        if (held) return;
        Block top = icicle;
        while (top.getY() + 1 < top.getWorld().getMaxHeight() && DeepFreeze.isIcicle(top.getRelative(BlockFace.UP).getType())) top = top.getRelative(BlockFace.UP);
        t.clearIciclesBelow(top.getRelative(BlockFace.UP));
    }

    private boolean clearOne(Block b) {
        var e = t.journal.get(WinterTerrain.key(b));
        if (e == null || !t.owned(b)) return true;
        try {
            Key cleared = WinterTerrain.key(b);
            t.cancel(cleared::equals);
            if (t.journal.intent(WinterTerrain.key(b), b.getBlockData().getAsString(), e.original()) != null) {
                b.setBlockData(Bukkit.createBlockData(e.original()), false);
                t.release(b);
            }
            return true;
        } catch (RuntimeException failure) {
            t.plugin.storageFailure(failure);
            return false;
        }
    }
}
