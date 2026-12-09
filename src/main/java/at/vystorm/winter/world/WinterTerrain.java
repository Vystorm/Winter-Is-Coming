package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Snow;
import org.bukkit.event.block.BlockFormEvent;

/**
 * All Bukkit access runs on the server thread. No forced chunk loads. The positions winter changed are kept per chunk
 * inside the chunk (1.24.2, {@link TrackedBlocks}); a planned change is recorded at the end of one tick and applied to
 * the world at the start of the next, so a saved chunk always holds the record of every block in it.
 */
public final class WinterTerrain implements AutoCloseable {
    private record ChunkKey(UUID world, int x, int z) { }
    private final WinterPlugin plugin;
    private final TrackedBlocks journal;
    private final ChunkRecordStorage chunkData;
    private final Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface area;
    /** The snow pass's round over the loaded chunks (1.27.0). */
    private final ChunkRounds<ChunkKey> rounds = new ChunkRounds<>();
    /** The tracking limit that stopped new snow, 0 while below it (1.24.2). */
    private int limitHit;
    private boolean applying;
    /**
     * Coastal frost walks the chunks with its own round and budget (1.24.2), so shore searches never stop the snow; the
     * same {@link ChunkRounds} walk as the snow since 1.27.0.
     */
    private final ChunkRounds<ChunkKey> frostRounds = new ChunkRounds<>();
    private final PassBudget budget = new PassBudget();
    /** Set when a shore search did not fit into this tick's cell budget; the frost cursor then stays on that column. */
    private boolean searchDeferred;
    // ---- time budget and done chunks (1.30.0) --------------------------------------------------------------------------
    /** The pass's time per tick ({@code performance.max-millis-per-tick}); the count limits stay as upper bounds. */
    private final TimeBudget time;
    /** Share of the time the frost may take first, before the snow (as its reserved share of the changes). */
    static final double FROST_TIME_SHARE = 0.25;
    /** Chunks with a change queued or in flight: a visit there never counts as clean (the change is not in the world yet). */
    private final Set<ChunkKey> pending = new HashSet<>();
    /** Set when the wind's ray budget cut a visit short: that visit does not count as clean. */
    private boolean incomplete;
    /** The frost ran in the last tick; /winter status counts a chunk as settled when every running pass is. */
    private boolean frostRuns;
    /** The inputs of the target as one value; a new value wakes every chunk. */
    private long inputs;
    private boolean inputsKnown;
    private int ticks;
    /** Work of the current and of the last second: visits, changes, nanoseconds used (for /winter status). */
    private long visits, changes, used, lastVisits, lastChanges, lastUsed;
    /** Chunks still to settle over the last half minute, sampled every second, for the estimate in /winter status. */
    private final ArrayDeque<long[]> progress = new ArrayDeque<>();
    /** A change waiting for its record; applied to the world only afterwards. */
    private static final class Op {
        final Key key;
        final String before, after;
        final long generation;
        final boolean form, release;
        boolean cancelled;
        /** A bulk edit wrote this position after the change was planned: the change is dropped, the edit decided (1.27.0). */
        boolean dropped;
        Op(Key key, String before, String after, long generation, boolean form, boolean release) {
            this.key = key;
            this.before = before;
            this.after = after;
            this.generation = generation;
            this.form = form;
            this.release = release;
        }
    }
    /** Changes collected this tick; written together at the end of the tick. */
    private final List<Op> batch = new ArrayList<>();
    private List<Op> inFlight = List.of();
    /** Records of the ops in {@link #inFlight}, written at the end of the last tick; null when nothing waits. */
    private List<TrackedBlocks.Entry> recorded;
    private boolean busy(Key key) {
        for (Op op : batch) if (op.key.equals(key)) return true;
        for (Op op : inFlight) if (op.key.equals(key)) return true;
        return false;
    }
    private void cancel(java.util.function.Predicate<Key> which) {
        for (Op op : batch) if (which.test(op.key)) op.cancelled = true;
        for (Op op : inFlight) if (which.test(op.key)) op.cancelled = true;
    }
    private void flush() {
        if (batch.isEmpty() || recorded != null) return;
        List<Op> ops = List.copyOf(batch);
        batch.clear();
        inFlight = ops;
        List<TrackedBlocks.Request> requests = new ArrayList<>(ops.size());
        for (Op op : ops) requests.add(new TrackedBlocks.Request(op.key, op.before, op.after, op.release));
        recorded = journal.apply(requests);
    }
    /**
     * @param journal the chunk records; their storage must be {@code chunkData}
     * @param area Core's area manager, {@code api.area()}; the region service is looked up per call as before
     */
    public WinterTerrain(WinterPlugin plugin, TrackedBlocks journal, ChunkRecordStorage chunkData, Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface area) {
        this(plugin, journal, chunkData, area, new TimeBudget(System::nanoTime));
    }

    WinterTerrain(WinterPlugin plugin, TrackedBlocks journal, ChunkRecordStorage chunkData, Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface area, TimeBudget time) {
        this.time = time;
        this.plugin = plugin;
        this.area = area;
        this.journal = journal;
        this.chunkData = chunkData;
    }
    /** The storage that keeps the records in the chunks' persistent data, for {@link TrackedBlocks}. */
    public static ChunkRecordStorage chunkStorage(org.bukkit.plugin.Plugin plugin) {
        return new ChunkRecordStorage(new NamespacedKey(plugin, "tracked"));
    }
    private static TrackedBlocks.ChunkId id(ChunkKey key) {
        return new TrackedBlocks.ChunkId(key.world(), key.x(), key.z());
    }
    private static TrackedBlocks.ChunkId id(Chunk c) {
        return new TrackedBlocks.ChunkId(c.getWorld().getUID(), c.getX(), c.getZ());
    }
    public void load(Chunk c) {
        ChunkKey key = new ChunkKey(c.getWorld().getUID(), c.getX(), c.getZ());
        World world = c.getWorld();
        chunkData.current(c);
        try {
            journal.load(id(c), (x, y, z) -> world.getBlockAt(x, y, z).getBlockData().getAsString(), world.getName());
        } finally {
            chunkData.current(null);
        }
        rounds.add(key);
        frostRounds.add(key);
        // A neighbour that comes into memory can change ramps, soft edges, biome blending and shore distances (1.30.0).
        wakeAround(key.world(), key.x(), key.z(), 1, frostReach());
        // A chunk that loads inside a snow-free circle is cleared like the rest of the circle (1.28.0).
        BuildAreas areas = plugin.buildAreas();
        if (areas != null && !areas.empty() && journal.active(id(c)) > 0 && areas.touches(key.world(), key.x(), key.z()))
            sweep.add(new BuildAreas.Clear(key.world(), (key.x() << 4) + 8, (key.z() << 4) + 8, 12), null);
    }
    /** The chunk's record is already stored in it; the chunk leaves the memory. */
    public void unload(Chunk c) {
        ChunkKey key = new ChunkKey(c.getWorld().getUID(), c.getX(), c.getZ());
        watchedShelter.removeIf(k -> k.world().equals(key.world()) && k.x() >> 4 == key.x() && k.z() >> 4 == key.z());
        rounds.remove(key);
        frostRounds.remove(key);
        wakeAround(key.world(), key.x(), key.z(), 1, frostReach());
        chunkData.current(c);
        try {
            journal.unload(id(c));
        } finally {
            chunkData.current(null);
        }
    }
    public void unloadWorld(World world) {
        watchedShelter.removeIf(k -> k.world().equals(world.getUID()));
        journal.unloadWorld(world.getUID());
    }
    // ---- done chunks (1.30.0) ------------------------------------------------------------------------------------------
    /** Chunks around a shore cell whose frost can depend on it: the longest shore search, rounded up, plus one. */
    private int frostReach() {
        var s = plugin.settings();
        return s == null ? 1 : (Math.max(s.oceanRadius(), s.inlandRadius()) + 15) / 16 + 1;
    }
    /**
     * Blocks around a changed block whose snow target can see it: ramps ({@link SnowDepth#RAMP_DISTANCE}), the smooth
     * cover's terrain term (8 / 1.5 blocks) and, with wind-blown snow, the rays' reach.
     */
    private int snowReach() {
        int reach = Math.max(SnowDepth.RAMP_DISTANCE, 6);
        var s = plugin.settings();
        if (s != null && windOn(s)) reach = Math.max(reach, WindRay.horizontalReach(s.windBlown().wind()) + 2);
        return reach;
    }
    /** Wakes the snow of every chunk within {@code snowRadius} and the frost within {@code frostRadius} chunks (square); negative = none. */
    private void wakeAround(UUID world, int cx, int cz, int snowRadius, int frostRadius) {
        if (!rounds.settling()) return;
        int r = Math.max(snowRadius, frostRadius);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            ChunkKey key = new ChunkKey(world, cx + dx, cz + dz);
            if (Math.abs(dx) <= snowRadius && Math.abs(dz) <= snowRadius) rounds.wake(key);
            if (Math.abs(dx) <= frostRadius && Math.abs(dz) <= frostRadius) frostRounds.wake(key);
        }
    }
    /** Wakes the snow of the chunks whose columns lie within {@code reach} blocks of x/z. */
    private void wakeSnowNear(UUID world, int x, int z, int reach) {
        if (!rounds.settling()) return;
        int[] span = chunkSpan(x, z, reach);
        for (int cx = span[0]; cx <= span[1]; cx++) for (int cz = span[2]; cz <= span[3]; cz++) rounds.wake(new ChunkKey(world, cx, cz));
    }
    /** Chunks (min x, max x, min z, max z) with a column within {@code reach} blocks of x/z. */
    static int[] chunkSpan(int x, int z, int reach) {
        return new int[]{(x - reach) >> 4, (x + reach) >> 4, (z - reach) >> 4, (z + reach) >> 4};
    }
    /**
     * A block changed outside the terrain pass (players, explosions, pistons, fluids, growth; 1.30.0): its chunk and the
     * neighbours whose snow can see it get work again; when the block is, or becomes, water or ice or lies next to
     * water, every chunk within the longest shore search gets frost work as well, otherwise the frost of its own chunk.
     * @param after the block's material afterwards, null when not known
     */
    public void changed(Block b, Material after) {
        // Without done chunks (max-millis-per-tick: 0) nothing needs waking: the walk of 1.29 visits every chunk anyway.
        if (!rounds.settling()) return;
        World world = b.getWorld();
        if (world == null) return;
        UUID id = world.getUID();
        int x = b.getX(), z = b.getZ();
        wakeSnowNear(id, x, z, snowReach());
        var s = plugin.settings();
        boolean water = s != null && s.frost()
                && (waterOrIce(b.getType()) || after != null && waterOrIce(after) || nextToWater(world, x, b.getY(), z));
        wakeAround(id, x >> 4, z >> 4, -1, water ? frostReach() : 0);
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
    /** Everything the target state depends on that is not in the chunk itself, as one value. */
    private long inputs(WinterSettings s, boolean lays, boolean touches, boolean thaw, boolean frost) {
        long h = System.identityHashCode(s);
        h = h * 31 + System.identityHashCode(plugin.switches());
        h = h * 31 + Double.hashCode(plugin.season().intensity());
        h = h * 31 + Objects.hashCode(plugin.season().phase());
        h = h * 31 + ((thaw ? 1 : 0) | (lays ? 2 : 0) | (touches ? 4 : 0) | (frost ? 8 : 0) | (limitHit > 0 ? 16 : 0)
                | (plugin.clock().enabled() ? 32 : 0) | (windOn(s) ? 64 : 0) | (holdsSeasonMelt() ? 128 : 0));
        h = h * 31 + plugin.generation();
        // The date: once a day every loaded chunk is looked at once more, also while the snow strength stays the same, so a
        // change no event reported (commands, other plugins, a region flag) is picked up by the next day at the latest.
        h = h * 31 + Objects.hashCode(plugin.date());
        var zones = plugin.zones();
        h = h * 31 + (zones == null ? 0 : zones.spots().hashCode() * 2L + (zones.limiting() ? 1 : 0));
        h = h * 31 + System.identityHashCode(plugin.buildAreas());
        // Season settings per world and spot, blizzard zones (1.32.0)
        h = h * 31 + plugin.localsRevision();
        return h;
    }
    /** Chebyshev chunk distance to the nearest player in the same world, Integer.MAX_VALUE without one. */
    private java.util.function.ToIntFunction<ChunkKey> playerDistances() {
        Map<UUID, List<int[]>> players = new HashMap<>();
        for (org.bukkit.entity.Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            players.computeIfAbsent(p.getWorld().getUID(), unused -> new ArrayList<>()).add(new int[]{l.getBlockX() >> 4, l.getBlockZ() >> 4});
        }
        return key -> {
            List<int[]> list = players.get(key.world());
            if (list == null) return Integer.MAX_VALUE;
            int best = Integer.MAX_VALUE;
            for (int[] p : list) best = Math.min(best, Math.max(Math.abs(p[0] - key.x()), Math.abs(p[1] - key.z())));
            return best;
        };
    }
    /** The time budget and done chunks are on ({@code performance.max-millis-per-tick} above 0). */
    public boolean timed() {
        return rounds.settling();
    }
    /** The last second: visits, changes, milliseconds per tick used, measured cost per change to apply and to record (us). */
    public double[] work() {
        return new double[]{lastVisits, lastChanges, lastUsed / 20.0 / 1e6, time.applyCost() / 1000, time.writeCost() / 1000};
    }
    /** Loaded chunks the terrain pass knows. */
    public int loadedChunks() {
        return rounds.known();
    }
    /** Loaded chunks with nothing left to do for the current inputs: settled for the snow and, while it runs, the frost. */
    public int settledChunks() {
        if (!frostRuns) return rounds.settledCount();
        int n = 0;
        for (ChunkKey key : rounds.settledKeys()) if (frostRounds.settled(key)) n++;
        return n;
    }
    /** Seconds until every loaded chunk is settled at the pace of the last half minute, -1 while unknown. */
    public long secondsLeft() {
        long left = loadedChunks() - settledChunks();
        if (left <= 0) return 0;
        if (progress.size() < 3) return -1;
        long[] first = progress.peekFirst(), last = progress.peekLast();
        double perSecond = (first[1] - last[1]) / ((last[0] - first[0]) / 1e9);
        return perSecond <= 0 ? -1 : (long)Math.ceil(left / perSecond);
    }
    /** Positions held in memory may not exceed the setting, or 256 per layer block and two more per loaded chunk. */
    public long limit() {
        var s = plugin.settings();
        long perChunk = 256L * ((s.layers() + 7) / 8 + 2);
        return Math.max(s.maxTracked(), perChunk * journal.loadedChunks());
    }
    /** The limit that stopped new snow and ice, 0 while winter is below it. */
    public int limitHit() {
        return limitHit;
    }
    public TrackedBlocks journal() {
        return journal;
    }
    public boolean applying() {
        return applying;
    }
    public static Key key(Block b) {
        return new Key(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
    }
    boolean temporarySnow(Block block) {
        if (block == null || block.getType() != Material.SNOW) return false;
        var entry = journal.get(key(block));
        return entry != null && "minecraft:air".equals(entry.original()) && entry.winterBlock(block.getBlockData().getAsString());
    }

    boolean restoreForMovement(Block block) {
        if (!temporarySnow(block)) return !owned(block);
        try {
            var k = key(block);
            cancel(k::equals);
            if (journal.intent(k, block.getBlockData().getAsString(), "minecraft:air") == null) return false;
            block.setType(Material.AIR, false);
            journal.forget(k);
            journal.commit();
            changed(block, Material.AIR);
            return true;
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            return false;
        }
    }

    public boolean owned(Block b) {
        var e = journal.get(key(b));
        return e != null && e.winterBlock(b.getBlockData().getAsString());
    }
    boolean unmanagedFormation(Block block, Material type) {
        var settings = plugin.settings();
        return !plugin.switches().laysSnow() || (type == Material.ICE && !settings.frost())
                || !allowed(block.getLocation()) || settings.excludedBiomes().contains(BiomeKeys.key(block.getBiome()));
    }
    public boolean allowed(Location loc) {
        if (plugin.zones() != null && !plugin.zones().allows(loc)) return false;   // spots and build mode: cheap, checked first
        WinterSettings s = plugin.settings();
        var regions = area.regions();
        boolean fallback = !s.protectRegions() || regions.at(loc).isEmpty();
        return regions.flag(loc, s.regionFlag(), fallback);
    }
    public void playerChanged(Block b) { SeasonPlants.unmark(b); }

    public void release(Block b) {
        changed(b, null);
        Key released = key(b);
        cancel(released::equals);
        try {
            journal.release(key(b));
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            throw failure;
        }
    }
    /**
     * A bulk edit wrote cells of one chunk without block events (1.27.0, {@link EditAware}): the same as a player's place
     * or break for each cell ({@link TrackedBlocks#edited}), and a change the plugin planned for one of those cells is
     * dropped. Server thread; nothing is read from the world.
     */
    public void edited(TrackedBlocks.EditedCells cells) {
        // The edited chunk and its neighbours get work again; water may have come or gone (1.30.0).
        wakeAround(cells.world(), cells.chunkX(), cells.chunkZ(), 1, frostReach());
        dropPlanned(cells);
        try {
            journal.edited(cells);
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            throw failure;
        }
    }
    private void dropPlanned(TrackedBlocks.EditedCells cells) {
        if (batch.isEmpty() && inFlight.isEmpty()) return;
        Map<Integer, List<Op>> here = null;
        for (List<Op> ops : List.of(batch, inFlight)) for (Op op : ops) {
            Key k = op.key;
            if (!k.world().equals(cells.world()) || k.x() >> 4 != cells.chunkX() || k.z() >> 4 != cells.chunkZ()) continue;
            if (here == null) here = new HashMap<>();
            here.computeIfAbsent(k.y() << 8 | (k.z() & 15) << 4 | k.x() & 15, p -> new ArrayList<>(1)).add(op);
        }
        if (here == null) return;
        for (int i = 0, n = cells.size(); i < n; i++) {
            List<Op> ops = here.get(cells.y(i) << 8 | (cells.z(i) & 15) << 4 | cells.x(i) & 15);
            if (ops != null) for (Op op : ops) op.dropped = true;
        }
        batch.removeIf(op -> op.dropped);
    }
    public void clear(Block b) {
        changed(b, null);
        // Cancel an in-flight new upper layer too: it may still be AIR and not owned yet.
        cancel(k -> k.world().equals(b.getWorld().getUID()) && k.x() == b.getX() && k.z() == b.getZ()
                && k.y() >= b.getY() && k.y() < b.getY() + SnowDepth.MAX_BLOCKS);
        List<Block> column = new ArrayList<>();
        if (!owned(b)) return;
        column.add(b);
        if (b.getType() == Material.SNOW) {
            Block cursor = b;
            for (int i = 1; i < SnowDepth.MAX_BLOCKS && cursor.getY() + 1 < cursor.getWorld().getMaxHeight(); i++) {
                cursor = cursor.getRelative(BlockFace.UP);
                if (cursor.getType() != Material.SNOW || !owned(cursor)) break;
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
        if (!DeepFreeze.isBrittleIce(b.getType()) || !owned(b)) return;
        var data = b.getBlockData();
        clear(b);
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
            if (!DeepFreeze.isIcicle(cell.getType()) || !owned(cell)) break;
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
        clearIciclesBelow(top.getRelative(BlockFace.UP));
    }
    private boolean clearOne(Block b) {
        var e = journal.get(key(b));
        if (e == null || !owned(b)) return true;
        try {
            Key cleared = key(b);
            cancel(cleared::equals);
            if (journal.intent(key(b), b.getBlockData().getAsString(), e.original()) != null) {
                b.setBlockData(Bukkit.createBlockData(e.original()), false);
                release(b);
            }
            return true;
        } catch (RuntimeException failure) {
            plugin.storageFailure(failure);
            return false;
        }
    }
    /** Runs every tick; all changes of a tick share one write of the changed chunk records. */
    public void cycle() {
        // The time budget starts before the planned changes of the last tick are applied: they belong to this tick (1.30.0).
        time.start((long)(plugin.settings().maxMillis() * 1_000_000));
        if (limitHit > 0 && journal.held() < limit()) limitHit = 0;
        try {
            int applying = inFlight.size();
            long t = time.now();
            if (!drain()) return;
            time.measuredApply(time.now() - t, applying);
            pending.clear();
            for (Op op : batch) pending.add(chunk(op.key));
            try {
                cycleBody();
            } finally {
                try {
                    int writing = batch.size();
                    long w = time.now();
                    flush();
                    if (recorded != null && inFlight.size() == writing) time.measuredWrite(time.now() - w, writing);
                    used += time.elapsed();
                } catch (RuntimeException failure) {
                    plugin.storageFailure(failure);
                }
            }
        } finally {
            // Removals of restored positions from drain(): stored in the same tick as the restored blocks.
            try {
                journal.commit();
            } catch (RuntimeException failure) {
                plugin.storageFailure(failure);
            }
        }
    }
    /** Season of the current terrain pass, computed once per pass instead of once per block (1.19.1). */
    private at.vystorm.winter.season.SeasonClock.Now cycleNow;
    /** Chunks whose plugin snow should be checked first (build mode, spot changes), with a cursor into their records. */
    private final ArrayDeque<ChunkKey> melt = new ArrayDeque<>();
    private final Map<ChunkKey, Integer> meltCursor = new HashMap<>();
    /** Queues the tracked chunks within {@code radius} blocks of x/z (radius < 0 = the whole world) to melt first. */
    public void prioritize(UUID world, double x, double z, int radius) {
        int cx = (int)Math.floor(x)>>4, cz = (int)Math.floor(z)>>4, r = radius < 0 ? Integer.MAX_VALUE : (radius>>4) + 1;
        // The zones changed there (season spots): those chunks get work again, snow may also come back (1.30.0).
        if (radius < 0) {
            rounds.wakeAll();
            frostRounds.wakeAll();
        } else wakeAround(world, cx, cz, r, r);
        for (TrackedBlocks.ChunkId id : journal.chunksWithRecords()) {
            ChunkKey key = new ChunkKey(id.world(), id.x(), id.z());
            if (!key.world().equals(world) || Math.abs(key.x() - cx) > r || Math.abs(key.z() - cz) > r || meltCursor.containsKey(key)) continue;
            melt.addLast(key);
            meltCursor.put(key, 0);
        }
    }
    // ---- snow-free building (1.28.0) ---------------------------------------------------------------------------------
    private final ClearSweep sweep = new ClearSweep();
    /** Queues a snow-free circle: the plugin's snow and ice inside go back to the original, nearest first. */
    public void clearCircle(BuildAreas.Clear circle, java.util.function.Consumer<ClearSweep.Done> done) {
        sweep.add(circle, done);
    }
    public ClearSweep sweep() {
        return sweep;
    }
    /** True when a snow-free building circle covers this column now. */
    private boolean buildFree(Block b) {
        BuildAreas areas = plugin.buildAreas();
        return areas != null && areas.free(b.getWorld().getUID(), b.getX(), b.getZ());
    }
    /**
     * The plugin's snow carries a block someone put on it (a solid block right above that is not the plugin's): a
     * snow-free circle leaves it for the thaw, so a build made on snow before 1.28.0 does not drop by a block now.
     */
    private boolean carriesBlock(Block snow) {
        if (snow.getY() + 1 >= snow.getWorld().getMaxHeight()) return false;
        Block above = snow.getRelative(BlockFace.UP);
        Material m = above.getType();
        if (m.isAir() || smallPlant(m) || m == Material.SNOW && owned(above)) return false;
        return m.isSolid();
    }
    private ClearSweep.Cells sweepCells(WinterSettings s) {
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
                        int n = journal.count(chunk);
                        // nextActive wraps round: the walk ends when it comes back to an earlier index
                        for (int i = journal.nextActive(chunk, 0), last = -1; i > last; last = i, i = i + 1 >= n ? -1 : journal.nextActive(chunk, i + 1)) {
                            Key k = journal.keyAt(chunk, i);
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
                Key key = key(block);
                var entry = journal.get(key);
                if (entry == null || entry.released() || !buildFree(block)) return ClearSweep.Visit.DONE;
                String current = block.getBlockData().getAsString();
                if (current.equals(entry.original()) || !entry.accepts(current)) return reconcile(block, s, true) ? ClearSweep.Visit.CHANGED : ClearSweep.Visit.DONE;
                if (busy(key)) return ClearSweep.Visit.WAIT;
                if (block.getType() == Material.SNOW && carriesBlock(block)) return ClearSweep.Visit.DONE;
                return reconcile(block, s, true) ? ClearSweep.Visit.CHANGED : ClearSweep.Visit.WAIT;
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
            if (m != Material.SNOW && !DeepFreeze.isIce(m) || !owned(below)) break;
            release(below);
            kept++;
            if (DeepFreeze.isIce(m)) break;
        }
        return kept;
    }
    /** Works through the melt queue within the change allowance; returns false when the allowance ran out. */
    private boolean drainMelt(WinterSettings s) {
        int checks = 0;
        while (!melt.isEmpty() && budget.mayChange() && checks < 256 && time.more(batch.size())) {
            ChunkKey ref = melt.peekFirst();
            World world = Bukkit.getWorld(ref.world());
            int records = journal.count(id(ref));
            int at = meltCursor.getOrDefault(ref, 0);
            if (world == null || !world.isChunkLoaded(ref.x(), ref.z()) || at >= records) {
                melt.removeFirst();
                meltCursor.remove(ref);
                continue;
            }
            meltCursor.put(ref, at + 1);
            checks++;
            Key k = journal.keyAt(id(ref), at);
            Block block = world.getBlockAt(k.x(), k.y(), k.z());
            if (!allowed(block.getLocation()) && reconcile(block, s, false)) budget.changed();
        }
        return budget.mayChange();
    }
    /**
     * Done chunks (1.30.0): switches them on with the time budget, wakes every chunk when an input of the target changed
     * and the chunks under build circles that came or went; once a second the numbers for /winter status and the order
     * of the round (nearest to players first, one full lap at a time).
     */
    private void trackWork(WinterSettings s, boolean timed, boolean lays, boolean touches, boolean thaw) {
        rounds.settling(timed);
        frostRounds.settling(timed);
        boolean frost = s.frost() && touches;
        frostRuns = frost;
        if (timed) {
            long value = inputs(s, lays, touches, thaw, frost);
            if (!inputsKnown || value != inputs) {
                resumeSurface = null;
                inputsKnown = true;
                inputs = value;
                rounds.wakeAll();
                frostRounds.wakeAll();
            }
            BuildAreas areas = plugin.buildAreas();
            if (areas != null && areas.drainChanged(c -> {
                int r = (c.radius() >> 4) + 1;
                wakeAround(c.world(), c.x() >> 4, c.z() >> 4, r, r);
            })) {
                rounds.wakeAll();
                frostRounds.wakeAll();
            }
        } else {
            inputsKnown = false;
            BuildAreas areas = plugin.buildAreas();
            if (areas != null) areas.drainChanged(c -> { });
        }
        if (ticks++ % 20 == 0) {
            lastVisits = visits;
            lastChanges = changes;
            lastUsed = used;
            visits = changes = used = 0;
            if (timed) {
                var distances = playerDistances();
                rounds.nearestFirst(distances);
                frostRounds.nearestFirst(distances);
                progress.addLast(new long[]{time.now(), loadedChunks() - settledChunks()});
                while (progress.size() > 31) progress.removeFirst();
            } else progress.clear();
        }
    }
    /**
     * Columns, changes and period of the pass's count limits: {@code performance.*-per-cycle} times the clock's boost.
     * Time budget (1.30.0): the shipped counts (96/16 per 20 ticks) would hold it back, so with the time budget on they
     * mean "no fixed cap" (8192 columns, 512 changes per tick); any other counts stay upper bounds. Without the time
     * budget the counts alone, as up to 1.29.
     */
    static int[] passCounts(boolean timed, boolean oldDefaults, int columns, int changes, int period, int boost) {
        if (timed && oldDefaults) return new int[]{8192, 512, 1};
        return new int[]{Math.min(8192, columns * boost), Math.min(512, changes * boost), period};
    }
    private void cycleBody() {
        var s = plugin.settings();
        var clock = plugin.clock();
        cycleNow = null;
        int boost = !clock.enabled() ? 1 : clock.mode() == at.vystorm.winter.season.SeasonClock.Mode.WEEKLY ? 8 : clock.mode() == at.vystorm.winter.season.SeasonClock.Mode.MONTHLY ? 4 : 1;
        boolean timed = s.timed();
        int[] counts = passCounts(timed, s.oldDefaultCounts(), s.columns(), s.changes(), s.period(), boost);
        budget.tick(counts[1], counts[2], Math.max(1, counts[0] / counts[2]), s.searchBudget());
        // snow.enabled (1.24.0): off = nothing new forms and the plugin's snow and ice stay as they are; a forced thaw
        // still clears them. The year-round plants (seasons.enabled) are a feature of their own.
        boolean thaw = plugin.state().data().thaw;
        boolean lays = plugin.switches().laysSnow(), touches = plugin.switches().touchesSnow(thaw);
        trackWork(s, timed, lays, touches, thaw);
        // Snow-free building (1.28.0): its own allowance on top of the passes, nothing at all while no circle waits.
        if (touches && !sweep.idle() && plugin.buildAreas() != null) {
            int perTick = plugin.buildAreas().settings().clearPerTick();
            sweep.run(perTick, perTick * 8, sweepCells(s), () -> time.more(batch.size()));
        }
        if (touches && !drainMelt(s)) return;
        if (touches) drainRecheck(s);
        // Frost first within its reserved share, then the snow, then the frost again with what the snow left (1.24.2).
        boolean frost = s.frost() && touches;
        if (frost) frostPass(s, true, lays, thaw);
        snowPass(s, lays, touches, thaw, clock);
        if (frost) frostPass(s, false, lays, thaw);
        if (touches) boostPass(s, lays, thaw);
    }
    /** Extra snow columns asked by permanent blizzard zones (1.32.0), done inside the tick so they share its write. */
    private record Boost(BlizzardZones.Zone zone, int columns) {}
    private final ArrayDeque<Boost> boosts = new ArrayDeque<>();
    private final java.util.Random boostRandom = new java.util.Random();
    /** Most extra columns of all zones together per tick. */
    static final int BOOST_COLUMNS_PER_TICK = 256;
    /** A blizzard zone asks for {@code columns} extra snow columns inside it (its build-up rate per second). */
    public void boost(BlizzardZones.Zone zone, int columns) {
        if (columns > 0 && boosts.size() < 64) boosts.add(new Boost(zone, Math.min(columns, 64)));
    }
    private void boostPass(WinterSettings s, boolean lays, boolean thaw) {
        if (!lays || thaw) { boosts.clear(); return; }
        int left = BOOST_COLUMNS_PER_TICK;
        Boost next;
        while (left > 0 && (next = boosts.poll()) != null) {
            BlizzardZones.Zone zone = next.zone();
            World world = Bukkit.getWorld(zone.world());
            if (world == null || !s.includes(world)) continue;
            for (int i = 0; i < next.columns() && left > 0; i++, left--) {
                double angle = boostRandom.nextDouble() * 2 * Math.PI, r = zone.radius() * Math.sqrt(boostRandom.nextDouble());
                int x = zone.x() + (int) Math.floor(Math.cos(angle) * r), z = zone.z() + (int) Math.floor(Math.sin(angle) * r);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                if (top.getY() < zone.minY() || top.getY() > zone.maxY()) continue;
                if (s.frost() && top.getType() == Material.WATER && ((Levelled) top.getBlockData()).getLevel() == 0) {
                    counted(freeze(top, s));
                    continue;
                }
                counted(sample(top, s));
            }
        }
    }
    /**
     * Coastal frost: forms ice on still water near a shore and melts ice whose shore is now too far. Its own chunk
     * cursor, column limit and search cell budget; a search that does not fit this tick waits on the same column, so
     * no water column is skipped without being evaluated (a skipped column could phase-lock the round-robin cursor).
     */
    private void frostPass(WinterSettings s, boolean reservedOnly, boolean lays, boolean thaw) {
        // The same walk as the snow (1.27.0): before, a record visit took (visits / 2) % records, so ice whose shore
        // went out of reach melted at about one cell per lap. Freezing keeps its columns: one new column per two visits.
        // 1.32.0: per world (its own season, a spot's or a blizzard zone's winter); each column asks its own place
        boolean freezing = lays && !thaw;
        frostRounds.run(timed(ChunkRounds.frost(budget, reservedOnly), reservedOnly ? FROST_TIME_SHARE : 1), true, new ChunkRounds.Chunks<>() {
            @Override public boolean loaded(ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return world != null && world.isChunkLoaded(ref.x(), ref.z());
            }
            @Override public int nextActive(ChunkKey ref, int from) {
                return journal.nextActive(id(ref), from);
            }
            @Override public boolean samples(ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return freezing && s.includes(world) && plugin.winterSomewhere(world);
            }
            @Override public int records(ChunkKey ref) {
                return journal.count(id(ref));
            }
            @Override public boolean pending(ChunkKey ref) {
                return pending.contains(ref);
            }
        }, new ChunkRounds.Work<>() {
            @Override public boolean record(ChunkKey ref, int index) {
                searchDeferred = false;
                incomplete = false;
                Key k = journal.keyAt(id(ref), index);
                if (k == null) return false;
                Block block = Bukkit.getWorld(ref.world()).getBlockAt(k.x(), k.y(), k.z());
                return counted(DeepFreeze.isIce(block.getType()) && reconcile(block, s, true));
            }
            @Override public boolean landscape(ChunkKey ref, int turn) {
                searchDeferred = false;
                incomplete = false;
                World world = Bukkit.getWorld(ref.world());
                int column = SnowDepth.column(ref.x(), ref.z(), turn / 2);
                int x = (ref.x()<<4) + (column & 15), z = (ref.z()<<4) + (column>>4);
                return counted(freeze(world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING), s));
            }
            @Override public boolean incomplete() {
                return incomplete;
            }
            @Override public boolean deferred() {
                return searchDeferred;
            }
        });
    }
    /**
     * One column per chunk visit ({@link ChunkRounds}): a record visit reconciles one tracked position, a landscape
     * column lays snow (winter) or grows plants (the rest of the year). Chunks with nothing to restore and nothing to
     * sample cost no column, given-up markers cost no visit (1.27.0).
     */
    private void snowPass(WinterSettings s, boolean lays, boolean touches, boolean thaw, at.vystorm.winter.season.SeasonClock clock) {
        // 1.32.0: whether a world has work comes from its places (its own season, spots with own settings, blizzard
        // zones); each column then asks the season of its own place.
        rounds.run(timed(ChunkRounds.snow(budget), 1), touches, new ChunkRounds.Chunks<>() {
            @Override public boolean loaded(ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return world != null && world.isChunkLoaded(ref.x(), ref.z());
            }
            @Override public int nextActive(ChunkKey ref, int from) {
                return journal.nextActive(id(ref), from);
            }
            @Override public boolean samples(ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return !thaw && s.includes(world) && (lays ? plugin.workSomewhere(world) : plugin.plantsSomewhere(world));
            }
            @Override public int records(ChunkKey ref) {
                return journal.count(id(ref));
            }
            @Override public boolean pending(ChunkKey ref) {
                return pending.contains(ref);
            }
        }, new ChunkRounds.Work<>() {
            @Override public boolean record(ChunkKey ref, int index) {
                incomplete = false;
                Key k = journal.keyAt(id(ref), index);
                return counted(k != null && reconcile(Bukkit.getWorld(ref.world()).getBlockAt(k.x(), k.y(), k.z()), s, false));
            }
            @Override public boolean landscape(ChunkKey ref, int turn) {
                incomplete = false;
                return counted(snowColumn(ref, turn));
            }
            @Override public boolean incomplete() {
                return incomplete;
            }
            private boolean snowColumn(ChunkKey ref, int turn) {
                World world = Bukkit.getWorld(ref.world());
                int column = SnowDepth.column(ref.x(), ref.z(), turn / 2);
                int x = (ref.x()<<4) + (column & 15), z = (ref.z()<<4) + (column>>4);
                Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                var local = localAt(world, x + 0.5, z + 0.5);
                if (!(lays && local.snowIntensity() > 0)) return local.plants() && local.intensity() <= 0 && grow(top, s, local);
                // Still water is the frost pass's work: a coast does not use up the snow's columns (1.24.2).
                if (s.frost() && top.getType() == Material.WATER && ((Levelled)top.getBlockData()).getLevel() == 0) {
                    budget.waterSkip();
                    return false;
                }
                return sample(top, s) || shelterSample(world, x, z, s);
            }
        });
    }
    /** A walk's budget with the tick's time in front (1.30.0); {@code share} of the limit for the frost's reserved turn. */
    private ChunkRounds.Budget timed(ChunkRounds.Budget inner, double share) {
        return ChunkRounds.timed(inner, () -> time.moreWithin(batch.size(), share));
    }
    /** Counts a visit and its change for /winter status. */
    private boolean counted(boolean changed) {
        visits++;
        if (changed) changes++;
        return changed;
    }
    private boolean holdsSeasonMelt() {
        return plugin.switches().holdsSeasonMelt(plugin.state().data().thaw, plugin.season().phase());
    }
    /** {@link #holdsSeasonMelt()} with the season of the block's own place (1.32.0). */
    private boolean holdsSeasonMelt(at.vystorm.winter.season.SeasonRules.Local here) {
        return plugin.switches().holdsSeasonMelt(plugin.state().data().thaw, here.phase());
    }
    /** The season of the block's place: blizzard zone, spot, world or global (1.32.0). */
    private at.vystorm.winter.season.SeasonRules.Local local(Block block) {
        return localAt(block.getWorld(), block.getX() + 0.5, block.getZ() + 0.5);
    }
    /** The season of a column; the global season when the plugin has no places yet (tests, early start). */
    private at.vystorm.winter.season.SeasonRules.Local localAt(World world, double x, double z) {
        var here = plugin.localColumn(world, x, z);
        if (here != null) return here;
        var global = plugin.season();
        double intensity = global == null ? 0 : global.intensity();
        return new at.vystorm.winter.season.SeasonRules.Local(at.vystorm.winter.season.SeasonClock.Season.WINTER, 0.5, intensity,
                global == null ? "OFF" : global.phase(), false, intensity, true, 1);
    }
    /** @param searchIce only the frost pass may search the shore of plugin ice; the snow pass leaves that ice to it */
    boolean reconcile(Block block, WinterSettings s, boolean searchIce) {
        var entry = journal.get(key(block));
        if (entry == null || entry.released()) return false;
        String current = block.getBlockData().getAsString();
        if (!entry.accepts(current)) {
            queueRelease(key(block));
            return false;
        }
        if (current.equals(entry.original())) {
            // Nothing left to restore here (1.24.2): the position leaves the record and the count.
            if (!busy(entry.key())) journal.forget(entry.key());
            return false;
        }
        if (current.equals("minecraft:air") && SeasonPlants.tallPlantData(entry.original())) {
            var here = local(block);
            boolean winter = s.includes(block.getWorld()) && !plugin.state().data().thaw && here.snowIntensity() > 0 && s.terrain().removeTallPlants();
            // A snow-free building circle gets its tall plants back as a thaw would (1.28.0).
            if ((winter || holdsSeasonMelt(here)) && !buildFree(block)) return false;
            if (entry.original().contains("half=upper") && !SeasonPlants.tallPlant(block.getRelative(BlockFace.DOWN).getType())) return false;
            return edit(block, entry.original(), false);
        }
        var here = local(block);
        double intensity = s.includes(block.getWorld()) && !plugin.state().data().thaw ? here.snowIntensity() : 0;
        // Restore our own temporary material even if an area became protected after placement.
        boolean restricted = !allowed(block.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(block.getBiome()))
                || DeepFreeze.isIce(block.getType()) && !s.frost()
                || DeepFreeze.isIcicle(block.getType()) && !iciclesOn(s);
        if (restricted) intensity = 0;
        // Icicles (1.34.0) have their own visit; they follow the same protection and spring-thaw hold as the snow.
        if (DeepFreeze.isIcicle(block.getType())) return icicleVisit(block, entry, here, intensity, restricted, !restricted && holdsSeasonMelt(here));
        // snow.spring-thaw.enabled false (1.24.0): after the peak the season itself melts nothing; restrictions still do.
        boolean hold = !restricted && holdsSeasonMelt(here);
        if (block.getType() == Material.SNOW) {
            // Keep the lower full block until its owned upper block has melted away.
            if (block.getY() + 1 < block.getWorld().getMaxHeight()) {
                Block above = block.getRelative(BlockFace.UP);
                if (above.getType() == Material.SNOW && owned(above)) return false;
            }
            // Outside season spots or near a builder: restore in one step instead of one layer per visit (1.20.1).
            // A forced thaw already knows the final target. Restore each exposed record in one journaled
            // edit so a dense migrated chunk does not need another full pass and save for every snow layer.
            if (plugin.state().data().thaw || plugin.zones() != null && !plugin.zones().allows(block.getLocation())) {
                // Snow that carries a block stays for the thaw inside a snow-free building circle (1.28.0).
                if (buildFree(block) && carriesBlock(block)) return false;
                return edit(block, entry.original(), false);
            }
            if (hold) return false;
            if (!snowSupportedAt(block, s)) intensity = 0;
            Block root = snowRoot(block);
            int offset = root == null ? SnowDepth.MAX_BLOCKS : block.getY() - root.getY();
            Snow snow = (Snow)block.getBlockData();
            if (root != null && !s.vegetationSnow() && coveredPlant(root)) intensity = 0;
            int target;
            boolean shelteredSnow = windOn(s) && sheltered(block, s);
            if (shelteredSnow) {
                // Wind-blown snow (1.25.0): the rays decide again, so a porch that was closed loses its snow. Sheltered
                // snow is one block at most; anything stacked on it melts.
                if (intensity > 0 && !budget.mayTrace()) {
                    incomplete = true;
                    return false;
                }
                target = root == block ? shelterTarget(shelterView(block.getWorld(), s), block, s, intensity) : 0;
            } else target = SnowDepth.atHeight(layers(root == null ? block : root, s, intensity), offset);
            if (snow.getLayers() > target) {
                // creep (1.25.0): the sheltered cell downwind takes half of this cell's layers, look at it again soon
                if (shelteredSnow) recheckDownwind(block, s);
                if (snow.getLayers() == 1) return edit(block, entry.original(), false);
                snow.setLayers(snow.getLayers() - 1);
                return edit(block, snow.getAsString(), false);
            }
        } else if (DeepFreeze.isIce(block.getType())) {
            if (hold) return false;
            // Protection, an excluded biome or frost switched off: straight back to the water, as before.
            if (restricted) return edit(block, entry.original(), false);
            IceStages.Stage now = DeepFreeze.isBrittleIce(block.getType()) ? IceStages.Stage.BRITTLE : IceStages.Stage.ICE;
            boolean stages = brittleOn();
            // The thaw (1.34.0): ice turns brittle first, brittle ice turns back into water.
            if (intensity == 0) return toStage(block, entry, IceStages.melt(now, stages));
            if (!searchIce) return false;
            int radius = radius(block, s, intensity), max = maxRadius(block, s);
            // Ice inside its radius (the usual case) is settled by the short search; only ice outside it pays the full one.
            if (!budget.maySearch(FrostBudget.bound(radius, s.searchBudget()))) {
                searchDeferred = true;
                return false;
            }
            var found = FrostBudget.meltDistance(block.getX(), block.getZ(), radius, max, s.searchBudget(), shore(block, s));
            budget.searched(found.visited());
            // Missing/temporarily unloaded shore is not evidence to melt existing ice.
            IceStages.Stage next = IceStages.target(now, stages, found.distance(), radius, plugin.deepFreeze().brittleEdge());
            if (next != now) return toStage(block, entry, next);
        }
        return false;
    }
    // ---- Minecraft 26.4 content (1.34.0) -----------------------------------------------------------------------------
    /** Brittle ice stages: the server has brittle ice and frost.brittle-ice.enabled is on. */
    boolean brittleOn() {
        return DeepFreeze.brittleIce() != null && plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.BRITTLE_ICE);
    }
    /** Icicles: the server has them, snow.icicles.enabled is on and wind-blown snow is on (they hang over its drifts). */
    boolean iciclesOn(WinterSettings s) {
        return DeepFreeze.icicle() != null && plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.ICICLES) && windOn(s);
    }
    /** What the frost writes on still water: brittle ice first where the server has it (1.34.0), ice otherwise. */
    private String freshIce() {
        return brittleOn() ? DeepFreeze.BRITTLE_ICE_DATA : DeepFreeze.ICE_DATA;
    }
    private boolean toStage(Block block, TrackedBlocks.Entry entry, IceStages.Stage stage) {
        return switch (stage) {
            case WATER -> edit(block, entry.original(), false);
            case BRITTLE -> DeepFreeze.brittleIce() == null ? edit(block, entry.original(), false) : edit(block, DeepFreeze.BRITTLE_ICE_DATA, false);
            case ICE -> edit(block, DeepFreeze.ICE_DATA, false);
        };
    }
    /**
     * One visit of an icicle segment of the plugin. It melts (lowest segment first, so nothing hangs in the air) when the
     * winter here is below {@code snow.icicles.min-strength}, the switch is off, the place became protected, or the
     * wind-blown snow under it is gone (a porch that was closed). While the thaw runs it drips.
     */
    private boolean icicleVisit(Block block, TrackedBlocks.Entry entry, at.vystorm.winter.season.SeasonRules.Local here,
                                double intensity, boolean restricted, boolean hold) {
        if (hold && !restricted) return false;
        Block below = block.getRelative(BlockFace.DOWN);
        boolean lowest = !(DeepFreeze.isIcicle(below.getType()) && owned(below));
        boolean melting = restricted || intensity < plugin.deepFreeze().icicleMinIntensity() || intensity <= 0 || !snowUnder(block);
        if (!melting) {
            if (lowest && "THAW".equals(here.phase())) drip(block, false);
            return false;
        }
        if (!lowest) return false;
        drip(block, true);
        return edit(block, entry.original(), false);
    }
    /** The plugin's snow lies on the ground under this icicle (the drift it belongs to). */
    private boolean snowUnder(Block icicle) {
        Block cell = icicle;
        for (int i = 0; i < 32 && cell.getY() > cell.getWorld().getMinHeight(); i++) {
            cell = cell.getRelative(BlockFace.DOWN);
            Material m = cell.getType();
            if (DeepFreeze.isIcicle(m) || m.isAir()) continue;
            return m == Material.SNOW && owned(cell);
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
    private boolean icicle(World world, ShelterView view, int x, int y, int z, WinterSettings s, double intensity) {
        if (!iciclesOn(s)) return false;
        DeepFreeze.Settings d = plugin.deepFreeze();
        if (intensity < d.icicleMinIntensity() || !Icicles.chosen(x, y, z, d.icicleShare())) return false;
        if (Shelter.under(view, x, y, z, s.windBlown().wind()) != 0) return false;
        int roof = Integer.MIN_VALUE, gap = 0;   // y can be negative: no sentinel inside the world
        for (int cy = y + 1; cy <= y + s.windBlown().maxHeight() + 1 && cy < world.getMaxHeight(); cy++) {
            Block cell = world.getBlockAt(x, cy, z);
            Material m = cell.getType();
            if (m.isAir() || DeepFreeze.isIcicle(m) && owned(cell)) { gap++; continue; }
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
            boolean ours = DeepFreeze.isIcicle(cell.getType()) && owned(cell);
            if (!ours && !cell.getType().isAir()) return false;
            if (!ours && (cell.getLightFromBlocks() >= 5 || !allowed(cell.getLocation()))) return false;
            return edit(cell, want, !ours);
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
    private int groundHeight(World world, int x, int z) {
        Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
        for (int i = 0; i < SnowDepth.MAX_BLOCKS && top.getType() == Material.SNOW && top.getY() > world.getMinHeight(); i++) top = top.getRelative(BlockFace.DOWN);
        return top.getY();
    }
    private int layers(Block b, WinterSettings s, double intensity) {
        if (intensity <= 0) return 0;
        if (s.terrain().cover() == SnowCover.Mode.SMOOTH) return smooth(b, s, intensity, s.terrain().ramps()).layers();
        int base = SnowDepth.target(s.layers(), intensity, b.getX(), b.getZ(), s.driftStrength(), edgeFactor(b, s));
        return s.terrain().ramps() ? SnowDepth.withRamp(base, stepDistance(b), intensity) : base;
    }
    // ---- smooth cover (1.27.0) -----------------------------------------------------------------------------------------
    /** Biome shares of 4x4 biome cells, per world; cleared when the settings or the world change or it grows large. */
    private final Map<Long, Double> biomeShares = new HashMap<>();
    private UUID biomeWorld;
    private WinterSettings biomeSettings;
    /** The smooth cover of the column whose snow starts at {@code root} ({@link SnowCover#target}). */
    private SnowCover.Result smooth(Block root, WinterSettings s, double intensity, boolean ramps) {
        World world = root.getWorld();
        if (!world.getUID().equals(biomeWorld) || biomeSettings != s || biomeShares.size() > 65536) {
            biomeShares.clear();
            biomeWorld = world.getUID();
            biomeSettings = s;
        }
        SnowCover.Ground ground = new SnowCover.Ground() {
            @Override public int height(int x, int z) {
                return world.isChunkLoaded(x >> 4, z >> 4) ? groundHeight(world, x, z) : Integer.MIN_VALUE;
            }
            @Override public boolean room(int x, int y, int z) {
                Block cell = world.getBlockAt(x, y, z);
                Material m = cell.getType();
                return m.isAir() || smallPlant(m) || m == Material.SNOW && owned(cell);
            }
            @Override public double biomeShare(int cellX, int cellZ) {
                long key = (long)cellX << 32 ^ (cellZ & 0xFFFFFFFFL);
                Double v = biomeShares.get(key);
                if (v != null) return v;
                int x = cellX * 4 + 2, z = cellZ * 4 + 2;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return Double.NaN;
                Block at = world.getBlockAt(x, Math.min(world.getMaxHeight() - 1, groundHeight(world, x, z) + 1), z);
                String biome = BiomeKeys.key(at.getBiome());
                double share = s.excludedBiomes().contains(biome) ? 0 : s.terrain().biomes().share(BiomeKeys.path(biome), at.getTemperature(), at.getHumidity());
                biomeShares.put(key, share);
                return share;
            }
        };
        return SnowCover.target(ground, root.getX(), root.getZ(), root.getY(),
                new SnowCover.Input(s.layers(), intensity, s.driftStrength(), edgeFactor(root, s), ramps, SnowCover.salt(world.getSeed())));
    }
    private double edgeFactor(Block root, WinterSettings s) {
        int width = s.transitionBlocks();
        if (width == 0) return 1;
        World world = root.getWorld();
        for (int distance = 1; distance <= width; distance++) for (int[] d : new int[][]{{1, 0},{-1, 0},{0, 1},{0, -1},{1, 1},{1, -1},{-1, 1},{-1, -1}}) {
            int x = root.getX() + d[0] * distance, z = root.getZ() + d[1] * distance;
            if (!world.isChunkLoaded(x>>4, z>>4)) continue;
            Block neighbor = world.getBlockAt(x, root.getY(), z);
            if (!allowed(neighbor.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(neighbor.getBiome())))
                return distance / (double)(width + 1);
        }
        return 1;
    }
    /** Single-block plants snow may cover; the original comes back on thaw. By name, so newer plants also work on older servers. */
    public static boolean smallPlant(Material material) {
        return Shelter.SMALL_PLANTS.contains(material.name());
    }
    private boolean coveredPlant(Block root) {
        var entry = journal.get(key(root));
        return entry != null && smallPlant(Bukkit.createBlockData(entry.original()).getMaterial());
    }
    /** Lowest contiguous owned snow position, bounded even after a configuration reduction. */
    private Block snowRoot(Block block) {
        Block root = block;
        for (int i = 0; i < SnowDepth.MAX_BLOCKS; i++) {
            if (root.getY() <= root.getWorld().getMinHeight()) return root;
            Block below = root.getRelative(BlockFace.DOWN);
            if (below.getType() != Material.SNOW || !owned(below)) return root;
            root = below;
        }
        return null;
    }
    private boolean groundSupportsSnow(Block base, WinterSettings s) {
        if (base.getY() + 1 >= base.getWorld().getMaxHeight() || !allowed(base.getLocation())
                || base.getType() == Material.SNOW || s.clearMaterials().contains(base.getType())
                || base.getState() instanceof org.bukkit.block.TileState) return false;
        if (base.getBlockData() instanceof org.bukkit.block.data.type.Leaves && !s.treeSnow()) return false;
        // Stairs and bottom slabs stay untouched; the listener keeps this snow from being removed by block updates.
        if (SeasonPlants.overlay(base.getBlockData()) != SeasonPlants.Overlay.NONE) return s.terrain().coverStairsAndSlabs();
        // Vanilla's actual snow-support rule includes leaves and solid top faces, not just occluding cubes.
        return Material.SNOW.createBlockData().isSupported(base.getRelative(BlockFace.UP));
    }
    private boolean snowSupportedAt(Block block, WinterSettings s) {
        if (block.getY() <= block.getWorld().getMinHeight()) return false;
        Block below = block.getRelative(BlockFace.DOWN);
        int depth = 0;
        while (below.getType() == Material.SNOW) {
            if (++depth >= SnowDepth.MAX_BLOCKS || !owned(below)
                    || ((Snow)below.getBlockData()).getLayers() != 8
                    || below.getY() <= below.getWorld().getMinHeight()) return false;
            below = below.getRelative(BlockFace.DOWN);
        }
        return groundSupportsSnow(below, s);
    }
    private boolean sample(Block top, WinterSettings s) {
        if (!allowed(top.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(top.getBiome()))) return false;
        double intensity = local(top).snowIntensity();
        if (intensity <= 0) return false;
        // Still water belongs to the frost pass (1.24.2).
        if (top.getType() == Material.WATER && s.frost() && ((Levelled)top.getBlockData()).getLevel() == 0) return false;
        if (DeepFreeze.isIce(top.getType()) || top.getY() + 1 >= top.getWorld().getMaxHeight()) return false;
        Block first = top.getType() == Material.SNOW || smallPlant(top.getType()) ? top : top.getRelative(BlockFace.UP);
        if (first.getType() == Material.SNOW && !owned(first)) return false;
        Block root = snowRoot(first);
        if (root == null || !snowSupportedAt(root, s) || !s.vegetationSnow() && coveredPlant(root)) return false;
        if (s.terrain().removeTallPlants() && SeasonPlants.tallPlant(root.getType())) {
            // Upper half first; both come back from the journal on thaw, lower half first.
            Block upper = root.getRelative(BlockFace.UP);
            if (SeasonPlants.tallPlant(upper.getType())) return edit(upper, "minecraft:air", true);
            return edit(root, "minecraft:air", true);
        }
        int total = layers(root, s, intensity);
        for (int offset = 0; offset < SnowDepth.MAX_BLOCKS && root.getY() + offset < root.getWorld().getMaxHeight(); offset++) {
            int target = SnowDepth.atHeight(total, offset);
            if (target == 0) return false;
            Block snow = root.getRelative(0, offset, 0);
            if (!allowed(snow.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(snow.getBiome()))) return false;
            int current = 0;
            if (snow.getType() == Material.SNOW) {
                if (!owned(snow)) return false;
                current = ((Snow)snow.getBlockData()).getLayers();
            } else if (smallPlant(snow.getType())) {
                if (!s.vegetationSnow() || offset != 0 || !SnowDepth.coversPlant(total)) return false;
            } else if (!snow.getType().isAir()) return false;
            if (current < target) {
                if (!snowSupportedAt(snow, s)) return false;
                Snow data = (Snow)Material.SNOW.createBlockData();
                data.setLayers(smallPlant(snow.getType()) ? SnowDepth.FIRST_LAYERS : current + 1);
                return edit(snow, data.getAsString(), true);
            }
            if (current < 8) return false;
        }
        return false;
    }
    // ---- wind-blown snow (1.25.0) -------------------------------------------------------------------------------------
    private ShelterView shelterView;
    private UUID shelterWorld;
    private boolean shelterLeaves, shelterPlants;
    private long raysTraced;
    /** Rays of wind-blown snow traced since the start and the block reads they and the filter needed. */
    public long raysTraced() {
        return raysTraced;
    }
    public long shelterReads() {
        return shelterView == null ? 0 : shelterReadsBefore + shelterView.reads();
    }
    private long shelterReadsBefore;
    boolean windOn(WinterSettings s) {
        return plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.WIND_BLOWN);
    }
    /** The world as the wind sees it, caches cleared: one evaluation per call. */
    private ShelterView shelterView(World world, WinterSettings s) {
        boolean leaves = s.windBlown().leavesBlock(), plants = s.vegetationSnow();
        if (shelterView == null || !world.getUID().equals(shelterWorld) || leaves != shelterLeaves || plants != shelterPlants) {
            if (shelterView != null) shelterReadsBefore += shelterView.reads();
            shelterView = new ShelterView(new ShelterView.Source() {
                public boolean chunkLoaded(int chunkX, int chunkZ) { return world.isChunkLoaded(chunkX, chunkZ); }
                public int heightmap(int x, int z) { return world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING); }
                public String material(int x, int y, int z) { return world.getBlockAt(x, y, z).getType().name(); }
                public boolean own(int x, int y, int z) { return owned(world.getBlockAt(x, y, z)); }
                public boolean takesSnow(int x, int y, int z) { return groundSupportsSnow(world.getBlockAt(x, y, z), plugin.settings()); }
                public int minY() { return world.getMinHeight(); }
                public int layers(int x, int y, int z) { return world.getBlockAt(x, y, z).getBlockData() instanceof Snow snow ? snow.getLayers() : 0; }
            }, leaves, plants);
            shelterWorld = world.getUID();
            shelterLeaves = leaves;
            shelterPlants = plants;
        }
        shelterView.reset();
        return shelterView;
    }
    /**
     * Wind-blown snow: one more layer on a sheltered block top of this column (under a roof edge or canopy) that the
     * wind reaches. Same edit, form event, records, budgets, spots, build mode, region flag and biomes as {@link #sample};
     * own ray budget per tick. False when nothing changed.
     */
    private boolean shelterSample(World world, int x, int z, WinterSettings s) {
        if (!windOn(s)) return false;
        if (!budget.mayTrace()) {
            // No rays left this tick: the column was not looked at by the wind, so the visit proves nothing (1.30.0).
            incomplete = true;
            return false;
        }
        WinterSettings.WindBlown wb = s.windBlown();
        ShelterView view = shelterView(world, s);
        if (!Shelter.candidate(view, x, z, wb.wind())) return false;
        double intensity = localAt(world, x + 0.5, z + 0.5).snowIntensity();
        if (intensity <= 0) return false;
        boolean resuming = resumeSurface != null && resumeSurface.world().equals(world.getUID())
                && resumeSurface.x() == x && resumeSurface.z() == z;
        int fromY = resuming ? resumeSurface.y() : Integer.MAX_VALUE;
        resumeSurface = null;
        for (int y : Shelter.surfaces(view, x, z, wb.maxHeight())) {
            if (y > fromY) continue;
            // A resumed visit may finish one surface before yielding, even on a very small time budget.
            if (!budget.mayTrace() || !resuming && !time.more(batch.size())) {
                if (s.timed()) resumeSurface = new Key(world.getUID(), x, y, z);
                incomplete = true;
                return false;
            }
            resuming = false;
            Block cell = world.getBlockAt(x, y, z);
            if (!allowed(cell.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(cell.getBiome()))) continue;
            if (cell.getType() == Material.SNOW && (!owned(cell) || !s.vegetationSnow() && coveredPlant(cell))) continue;
            int current = cell.getType() == Material.SNOW ? ((Snow)cell.getBlockData()).getLayers() : 0;
            // Icicles (1.34.0) grow over the plugin's wind-blown snow at a roof edge.
            if (current > 0 && cell.getType() == Material.SNOW && icicle(world, view, x, y, z, s, intensity)) return true;
            if (current >= Math.min(8, wb.maxLayers())) continue;
            int target = shelterTarget(view, cell, s, intensity);
            if (current >= target) continue;
            Snow data = (Snow)Material.SNOW.createBlockData();
            data.setLayers(smallPlant(cell.getType()) ? SnowDepth.FIRST_LAYERS : current + 1);
            return edit(cell, data.getAsString(), true);
        }
        return false;
    }
    private Key resumeSurface;
    /** The snow lies below the column's highest blocking block (a roof or canopy over it), not on the open top. */
    boolean sheltered(Block snow, WinterSettings s) {
        World world = snow.getWorld();
        if (snow.getY() > world.getHighestBlockYAt(snow.getX(), snow.getZ(), HeightMap.MOTION_BLOCKING)) return false;
        boolean underRoof = snow.getY() < shelterView(world, s).height(snow.getX(), snow.getZ());
        if (underRoof && s.timed()) watchedShelter.add(key(snow));
        return underRoof;
    }
    // One background cone per 16 ticks across all loaded worlds (0.5 rays/tick).
    // Reconciliation re-registers a cell only while it is still our sheltered snow.
    private final LinkedHashSet<Key> watchedShelter = new LinkedHashSet<>();
    private int shelterDelay;
    // Early re-check after a block was placed near sheltered snow: the positions wait here for the next ticks.
    private final ArrayDeque<Key> recheck = new ArrayDeque<>();
    private final Set<Key> recheckQueued = new HashSet<>();
    /** At most this many positions wait for an early re-check; the normal reconcile still reaches the rest. */
    static final int RECHECK_LIMIT = 4096;
    /**
     * A player placed a block: tracked snow whose rays it may cross ({@link Shelter#mayShade}) is checked again within
     * the next ticks instead of at the next visit of the pass. Only record lookups here, no block reads.
     */
    public void placed(Block placed) {
        WinterSettings s = plugin.settings();
        if (s == null || !windOn(s)) return;
        World world = placed.getWorld();
        WindRay.Wind wind = s.windBlown().wind();
        Shelter.Shade shade = Shelter.Shade.of(wind);
        int reach = WindRay.horizontalReach(wind) + 2, px = placed.getX(), py = placed.getY(), pz = placed.getZ();
        Map<TrackedBlocks.ChunkId, Boolean> records = new HashMap<>();
        UUID id = world.getUID();
        for (int dz = -reach; dz <= reach; dz++) for (int dx = -reach; dx <= reach; dx++) {
            int x = px + dx, z = pz + dz;
            TrackedBlocks.ChunkId chunk = new TrackedBlocks.ChunkId(id, x >> 4, z >> 4);
            if (!records.computeIfAbsent(chunk, c -> journal.count(c) > 0)) continue;
            for (int y = py; y >= py - wind.maxHeight() && y > world.getMinHeight(); y--) {
                if (!shade.test(px, py, pz, x, y, z)) continue;
                Key key = new Key(id, x, y, z);
                var entry = journal.get(key);
                if (entry == null || entry.released() || recheckQueued.size() >= RECHECK_LIMIT) continue;
                if (recheckQueued.add(key)) recheck.addLast(key);
            }
        }
    }
    /**
     * Sheltered snow shrinks: the cell one step downwind may hold creep that depends on it ({@link Shelter#upwindLayers}),
     * so it waits for an early re-check too; a closed porch then loses its snow cell after cell without waiting for the
     * pass. Only a record lookup, no block read.
     */
    private void recheckDownwind(Block block, WinterSettings s) {
        int[] up = Shelter.upwindStep(s.windBlown().wind());
        Key key = new Key(block.getWorld().getUID(), block.getX() - up[0], block.getY(), block.getZ() - up[1]);
        var entry = journal.get(key);
        if (entry == null || entry.released() || recheckQueued.size() >= RECHECK_LIMIT) return;
        if (recheckQueued.add(key)) recheck.addLast(key);
    }
    /** Positions waiting for an early re-check (tests, status). */
    public int rechecksWaiting() {
        return recheck.size();
    }
    /** Works through the early re-checks within the change and ray budgets; a position that still changes stays queued. */
    private void drainRecheck(WinterSettings s) {
        if (!s.timed() || !windOn(s)) watchedShelter.clear();
        if (shelterDelay > 0) shelterDelay--;
        if (shelterDelay == 0 && !watchedShelter.isEmpty() && time.more(batch.size()) && budget.mayChange()) {
            Key key = watchedShelter.removeFirst();
            if (recheckQueued.add(key)) recheck.addLast(key);
            shelterDelay = 16;
        }
        int visits = Math.min(256, recheck.size());
        while (visits-- > 0 && budget.mayChange() && budget.mayTrace() && time.more(batch.size())) {
            Key key = recheck.pollFirst();
            recheckQueued.remove(key);
            World world = Bukkit.getWorld(key.world());
            if (world == null || !world.isChunkLoaded(key.x() >> 4, key.z() >> 4)) continue;
            Block block = world.getBlockAt(key.x(), key.y(), key.z());
            if (block.getType() != Material.SNOW) continue;
            if (reconcile(block, s, false)) {
                budget.changed();
                // one layer per visit: look again once this change is in the world (next tick)
                if (recheckQueued.add(key)) recheck.addLast(key);
            }
        }
    }
    /**
     * Layers a sheltered block top should carry now ({@link Shelter#target}): the cone's free rays scale the normal depth
     * capped by max-layers and headroom, one layer less per cell under the roof, half of the sheltered neighbour's snow
     * upwind (no ramps under roofs).
     */
    private int shelterTarget(ShelterView view, Block cell, WinterSettings s, double intensity) {
        if (intensity <= 0) return 0;
        int depth = s.terrain().cover() == SnowCover.Mode.SMOOTH ? smooth(cell, s, intensity, false).base()
                : SnowDepth.target(s.layers(), intensity, cell.getX(), cell.getZ(), s.driftStrength(), edgeFactor(cell, s));
        if (depth <= 0) return 0;
        budget.traced(WindRay.CONE_RAYS);
        raysTraced += WindRay.CONE_RAYS;
        return Shelter.target(view, cell.getX(), cell.getY(), cell.getZ(), s.windBlown().wind(), depth, s.windBlown().maxLayers());
    }
    /** Spring, summer and autumn on the highest ground only, so nothing under a roof or on farmland changes. Not journaled: the next season decides again. */
    private boolean grow(Block ground, WinterSettings s, at.vystorm.winter.season.SeasonRules.Local here) {
        if (ground.getY() + 2 >= ground.getWorld().getMaxHeight() || ground.getType() != Material.GRASS_BLOCK) return false;
        if (!allowed(ground.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(ground.getBiome()))) return false;
        // 1.32.0: the season of this place (world or spot settings), no longer one season for all worlds
        var now = new at.vystorm.winter.season.SeasonClock.Now(here.season(), here.progress());
        Block first = ground.getRelative(BlockFace.UP), upper = first.getRelative(BlockFace.UP);
        long seed = ground.getWorld().getSeed();
        var season = now.season();
        if (SeasonPlants.removeOwned(season, first, upper)) return true;
        if (!first.getType().isAir()) return false;
        switch (SeasonPlants.plan(season, now.progress(), seed, ground.getX(), ground.getZ())) {
            case SHORT -> first.setType(Material.SHORT_GRASS, false);
            case FLOWER -> first.setType(ground.getX() % 2 == 0 ? Material.POPPY : Material.DANDELION, false);
            case BERRY -> {
                first.setBlockData(Bukkit.createBlockData("minecraft:sweet_berry_bush[age=3]"), false);
                SeasonPlants.mark(first, false);
            }
            case TALL -> {
                if (!upper.getType().isAir()) return false;
                first.setBlockData(Bukkit.createBlockData("minecraft:tall_grass[half=lower]"), false);
                upper.setBlockData(Bukkit.createBlockData("minecraft:tall_grass[half=upper]"), false);
                SeasonPlants.mark(first, true);
                SeasonPlants.mark(upper, true);
            }
            case NONE -> {
                return false;
            }
        }
        return true;
    }
    private int radius(Block b, WinterSettings s, double intensity) {
        int max = BiomeKeys.path(BiomeKeys.key(b.getBiome())).contains("ocean") ? s.oceanRadius() : s.inlandRadius();
        double uneven = 0.85 + Math.floorMod(Objects.hash(b.getX() / 3, b.getZ() / 3), 100) / 100.0 * 0.15;
        return (int)Math.floor(max * intensity * uneven);
    }
    private static int maxRadius(Block b, WinterSettings s) {
        return BiomeKeys.path(BiomeKeys.key(b.getBiome())).contains("ocean") ? s.oceanRadius() : s.inlandRadius();
    }
    /** Ice on still water whose shore lies within the current radius; the search stops at that radius (1.24.2). */
    private boolean freeze(Block top, WinterSettings s) {
        if (top.getType() != Material.WATER || ((Levelled)top.getBlockData()).getLevel() != 0) return false;
        if (!allowed(top.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(top.getBiome()))) return false;
        int radius = radius(top, s, local(top).snowIntensity());
        if (radius < 1) return false;
        if (!budget.maySearch(FrostBudget.bound(radius, s.searchBudget()))) {
            searchDeferred = true;
            return false;
        }
        var found = FrostBudget.freezes(top.getX(), top.getZ(), radius, s.searchBudget(), shore(top, s));
        budget.searched(found.visited());
        if (found.distance() > 0 && found.distance() <= radius) return edit(top, freshIce(), true);
        return false;
    }
    private FrostBudget.Surface shore(Block start, WinterSettings s) {
        World world = start.getWorld();
        int y = start.getY();
        return (x, z) -> {
            if (!world.isChunkLoaded(x>>4, z>>4)) return FrostBudget.Cell.UNKNOWN;
            Block b = world.getBlockAt(x, y, z);
            if (b.getType() == Material.WATER && ((Levelled)b.getBlockData()).getLevel() == 0 || DeepFreeze.isIce(b.getType()) && owned(b)) return FrostBudget.Cell.WATER;
            if (s.shores().contains(b.getType()) && y - 2 >= world.getMinHeight()
                    && s.shores().contains(world.getBlockAt(x, y - 1, z).getType()) && s.shores().contains(world.getBlockAt(x, y - 2, z).getType())) return FrostBudget.Cell.SHORE;
            return FrostBudget.Cell.BLOCKED;
        };
    }
    private boolean edit(Block b, String next, boolean formEvent) {
        var key = key(b);
        var previous = journal.get(key);
        if (previous == null && journal.held() >= limit()) {
            // Never silent (1.24.2): the admin hears it once in the console and sees it in /winter status.
            if (limitHit == 0) plugin.trackingLimitReached(limit());
            limitHit = (int)Math.min(Integer.MAX_VALUE, limit());
            return false;
        }
        String current = b.getBlockData().getAsString();
        if (current.equals(next)) return false;
        if (previous != null && !previous.accepts(current)) return false;
        if (formEvent) {
            BlockState proposed = b.getState();
            proposed.setBlockData(Bukkit.createBlockData(next));
            BlockFormEvent event = new BlockFormEvent(b, proposed);
            applying = true;
            try {
                Bukkit.getPluginManager().callEvent(event);
            } finally {
                applying = false;
            }
            if (event.isCancelled() || !b.getBlockData().getAsString().equals(current) || !proposed.getBlockData().getAsString().equals(next)) return false;
        }
        if (busy(key)) return false;
        queue(new Op(key, current, next, plugin.generation(), formEvent, false));
        return true;
    }
    private void queueRelease(Key key) {
        if (busy(key)) return;
        queue(new Op(key, null, null, plugin.generation(), false, true));
    }
    /**
     * Every planned change (1.30.0): its chunk counts as pending until the change is in the world, and both walks of that
     * chunk and the snow of the neighbours that can see it get work again.
     */
    private void queue(Op op) {
        batch.add(op);
        ChunkKey chunk = chunk(op.key);
        pending.add(chunk);
        frostRounds.wake(chunk);
        if (rounds.settling()) wakeSnowNear(op.key.world(), op.key.x(), op.key.z(), snowReach());
    }
    private static ChunkKey chunk(Key key) {
        return new ChunkKey(key.world(), key.x() >> 4, key.z() >> 4);
    }
    /** Apply only recorded intents (recorded last tick); recheck chunks, epoch, protection and block data for each. */
    private boolean drain() {
        if (recorded == null) return true;
        List<Op> ops = inFlight;
        List<TrackedBlocks.Entry> entries = recorded;
        recorded = null;
        inFlight = List.of();
        try {
            for (int i = 0; i < ops.size(); i++) apply(ops.get(i), entries.get(i));
        } catch (Exception failure) {
            plugin.storageFailure(failure);
            return false;
        }
        return true;
    }
    private void apply(Op op, TrackedBlocks.Entry entry) {
        if (entry == null || op.release || op.dropped) return;
        Key key = op.key;
        String before = op.before, after = op.after;
        World world = Bukkit.getWorld(key.world());
        if (op.cancelled) {
            queueRelease(key);
            return;
        }
        if (world == null || !world.isChunkLoaded(key.x()>>4, key.z()>>4) || op.generation != plugin.generation()) return;
        Block block = world.getBlockAt(key.x(), key.y(), key.z());
        if (!block.getBlockData().getAsString().equals(before)) {
            queueRelease(key);
            return;
        }
        if (op.form && (!plugin.controls(world) || !plugin.switches().laysSnow() || !allowed(block.getLocation()))) return;
        boolean snowForm = op.form && after.startsWith("minecraft:snow[");
        if (snowForm && (!snowSupportedAt(block, plugin.settings()) || smallPlant(block.getType()) && !plugin.settings().vegetationSnow())) return;
        // Protection can change in between. Re-fire immediately before applying.
        if (op.form) {
            BlockState state = block.getState();
            state.setBlockData(Bukkit.createBlockData(after));
            BlockFormEvent event = new BlockFormEvent(block, state);
            applying = true;
            try {
                Bukkit.getPluginManager().callEvent(event);
            } finally {
                applying = false;
            }
            if (event.isCancelled() || !state.getBlockData().getAsString().equals(after)
                    || !block.getBlockData().getAsString().equals(before)) return;
        }
        if (snowForm && (!snowSupportedAt(block, plugin.settings()) || smallPlant(block.getType()) && !plugin.settings().vegetationSnow())) return;
        block.setBlockData(Bukkit.createBlockData(after), false);
        // The original block is back: nothing is left to restore at this position (1.24.2).
        if (after.equals(entry.original())) journal.forget(key);
    }
    @Override public void close() {
        // An un-applied intent remains in its chunk's record for reconciliation on restart.
        journal.commit();
    }
}
