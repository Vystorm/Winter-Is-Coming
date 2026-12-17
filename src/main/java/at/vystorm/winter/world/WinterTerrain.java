package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.type.Snow;
import org.bukkit.event.block.BlockFormEvent;

/**
 * All Bukkit access runs on the server thread. No forced chunk loads. The positions winter changed are kept per chunk
 * inside the chunk (1.24.2, {@link TrackedBlocks}); a planned change is recorded at the end of one tick and applied to
 * the world at the start of the next, so a saved chunk always holds the record of every block in it.
 */
public final class WinterTerrain implements AutoCloseable {
    record ChunkKey(UUID world, int x, int z) { }
    /** Internal part of this class, see {@link TerrainWake}. */
    private volatile TerrainWake wakingPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainWake waking() {
        TerrainWake h = wakingPart;
        if (h == null) synchronized (partsLock) {
            h = wakingPart;
            if (h == null) wakingPart = h = new TerrainWake(this);
        }
        return h;
    }
    /** Internal part of this class, see {@link TerrainClearing}. */
    private volatile TerrainClearing clearingPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainClearing clearing() {
        TerrainClearing h = clearingPart;
        if (h == null) synchronized (partsLock) {
            h = clearingPart;
            if (h == null) clearingPart = h = new TerrainClearing(this);
        }
        return h;
    }
    /** Internal part of this class, see {@link TerrainSweep}. */
    private volatile TerrainSweep sweepingPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainSweep sweeping() {
        TerrainSweep h = sweepingPart;
        if (h == null) synchronized (partsLock) {
            h = sweepingPart;
            if (h == null) sweepingPart = h = new TerrainSweep(this);
        }
        return h;
    }
    /** Internal part of this class, see {@link TerrainPasses}. */
    private volatile TerrainPasses passesPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainPasses passes() {
        TerrainPasses h = passesPart;
        if (h == null) synchronized (partsLock) {
            h = passesPart;
            if (h == null) passesPart = h = new TerrainPasses(this);
        }
        return h;
    }
    /** Internal part of this class, see {@link TerrainWind}. */
    private volatile TerrainWind windPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainWind wind() {
        TerrainWind h = windPart;
        if (h == null) synchronized (partsLock) {
            h = windPart;
            if (h == null) windPart = h = new TerrainWind(this);
        }
        return h;
    }
    /** Guards the one-time creation of the internal parts below. */
    private final Object partsLock = new Object();
    /** Internal part of this class, see {@link TerrainCover}. */
    private volatile TerrainCover coverPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainCover cover() {
        TerrainCover h = coverPart;
        if (h == null) synchronized (partsLock) {
            h = coverPart;
            if (h == null) coverPart = h = new TerrainCover(this);
        }
        return h;
    }
    /** Internal part of this class, see {@link TerrainIcicles}. */
    private volatile TerrainIcicles iciclesPart;
    /** Made on first use, once (a Mockito spy then gets its own part that calls back into the spy). */
    TerrainIcicles icicles() {
        TerrainIcicles h = iciclesPart;
        if (h == null) synchronized (partsLock) {
            h = iciclesPart;
            if (h == null) iciclesPart = h = new TerrainIcicles(this);
        }
        return h;
    }
    final WinterPlugin plugin;
    final TrackedBlocks journal;
    private final ChunkRecordStorage chunkData;
    private final Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface area;
    /** The snow pass's round over the loaded chunks (1.27.0). */
    final ChunkRounds<ChunkKey> rounds = new ChunkRounds<>();
    /** The tracking limit that stopped new snow, 0 while below it (1.24.2). */
    private int limitHit;
    private boolean applying;
    /**
     * Coastal frost walks the chunks with its own round and budget (1.24.2), so shore searches never stop the snow; the
     * same {@link ChunkRounds} walk as the snow since 1.27.0.
     */
    final ChunkRounds<ChunkKey> frostRounds = new ChunkRounds<>();
    final PassBudget budget = new PassBudget();
    /** Set when a shore search did not fit into this tick's cell budget; the frost cursor then stays on that column. */
    boolean searchDeferred;
    // ---- time budget and done chunks (1.30.0) --------------------------------------------------------------------------
    /** The pass's time per tick ({@code performance.max-millis-per-tick}); the count limits stay as upper bounds. */
    final TimeBudget time;
    /** Share of the time the frost may take first, before the snow (as its reserved share of the changes). */
    static final double FROST_TIME_SHARE = 0.25;
    /** Chunks with a change queued or in flight: a visit there never counts as clean (the change is not in the world yet). */
    final Set<ChunkKey> pending = new HashSet<>();
    /** Set when the wind's ray budget cut a visit short: that visit does not count as clean. */
    boolean incomplete;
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
    static final class Op {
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
    final List<Op> batch = new ArrayList<>();
    List<Op> inFlight = List.of();
    /** Records of the ops in {@link #inFlight}, written at the end of the last tick; null when nothing waits. */
    private List<TrackedBlocks.Entry> recorded;
    boolean busy(Key key) {
        for (Op op : batch) if (op.key.equals(key)) return true;
        for (Op op : inFlight) if (op.key.equals(key)) return true;
        return false;
    }
    void cancel(java.util.function.Predicate<Key> which) {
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
    static TrackedBlocks.ChunkId id(ChunkKey key) {
        return new TrackedBlocks.ChunkId(key.world(), key.x(), key.z());
    }
    static TrackedBlocks.ChunkId id(Chunk c) {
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
        wind().watchedShelter.removeIf(k -> k.world().equals(key.world()) && k.x() >> 4 == key.x() && k.z() >> 4 == key.z());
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
        wind().watchedShelter.removeIf(k -> k.world().equals(world.getUID()));
        journal.unloadWorld(world.getUID());
    }
    int frostReach() { return waking().frostReach(); }
    void wakeAround(UUID world, int cx, int cz, int snowRadius, int frostRadius) { waking().wakeAround(world, cx, cz, snowRadius, frostRadius); }
    /** Chunks (min x, max x, min z, max z) with a column within {@code reach} blocks of x/z. */
    static int[] chunkSpan(int x, int z, int reach) {
        return new int[]{(x - reach) >> 4, (x + reach) >> 4, (z - reach) >> 4, (z + reach) >> 4};
    }
    public void changed(Block b, Material after) { waking().changed(b, after); }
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
    public void edited(TrackedBlocks.EditedCells cells) { clearing().edited(cells); }
    public void clear(Block b) { clearing().clear(b); }
    public void breakBrittle(Block b) { clearing().breakBrittle(b); }
    public void clearIciclesBelow(Block above) { clearing().clearIciclesBelow(above); }
    public void icicleSupport(Block icicle) { clearing().icicleSupport(icicle); }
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
    final Map<ChunkKey, Integer> meltCursor = new HashMap<>();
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
    final ClearSweep sweep = new ClearSweep();
    public void clearCircle(BuildAreas.Clear circle, java.util.function.Consumer<ClearSweep.Done> done) { sweeping().clearCircle(circle, done); }
    public ClearSweep sweep() { return sweeping().sweep(); }
    public int keepUnder(Block placed) { return sweeping().keepUnder(placed); }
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
                wind().resumeSurface = null;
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
            sweep.run(perTick, perTick * 8, sweeping().sweepCells(s), () -> time.more(batch.size()));
        }
        if (touches && !drainMelt(s)) return;
        if (touches) wind().drainRecheck(s);
        // Frost first within its reserved share, then the snow, then the frost again with what the snow left (1.24.2).
        boolean frost = s.frost() && touches;
        if (frost) passes().frostPass(s, true, lays, thaw);
        passes().snowPass(s, lays, touches, thaw, clock);
        if (frost) passes().frostPass(s, false, lays, thaw);
        if (touches) passes().boostPass(s, lays, thaw);
    }
    final java.util.Random boostRandom = new java.util.Random();
    public void boost(BlizzardZones.Zone zone, int columns) { passes().boost(zone, columns); }
    /** A walk's budget with the tick's time in front (1.30.0); {@code share} of the limit for the frost's reserved turn. */
    ChunkRounds.Budget timed(ChunkRounds.Budget inner, double share) {
        return ChunkRounds.timed(inner, () -> time.moreWithin(batch.size(), share));
    }
    /** Counts a visit and its change for /winter status. */
    boolean counted(boolean changed) {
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
    at.vystorm.winter.season.SeasonRules.Local local(Block block) {
        return localAt(block.getWorld(), block.getX() + 0.5, block.getZ() + 0.5);
    }
    /** The season of a column; the global season when the plugin has no places yet (tests, early start). */
    at.vystorm.winter.season.SeasonRules.Local localAt(World world, double x, double z) {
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
            if ((winter || holdsSeasonMelt(here)) && !sweeping().buildFree(block)) return false;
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
        if (DeepFreeze.isIcicle(block.getType())) return icicles().icicleVisit(block, entry, here, intensity, restricted, !restricted && holdsSeasonMelt(here));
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
                if (sweeping().buildFree(block) && sweeping().carriesBlock(block)) return false;
                return edit(block, entry.original(), false);
            }
            if (hold) return false;
            if (!cover().snowSupportedAt(block, s)) intensity = 0;
            Block root = cover().snowRoot(block);
            int offset = root == null ? SnowDepth.MAX_BLOCKS : block.getY() - root.getY();
            Snow snow = (Snow)block.getBlockData();
            if (root != null && !s.vegetationSnow() && cover().coveredPlant(root)) intensity = 0;
            int target;
            boolean shelteredSnow = windOn(s) && sheltered(block, s);
            if (shelteredSnow) {
                // Wind-blown snow (1.25.0): the rays decide again, so a porch that was closed loses its snow. Sheltered
                // snow is one block at most; anything stacked on it melts.
                if (intensity > 0 && !budget.mayTrace()) {
                    incomplete = true;
                    return false;
                }
                target = root == block ? wind().shelterTarget(wind().shelterView(block.getWorld(), s), block, s, intensity) : 0;
            } else target = SnowDepth.atHeight(icicles().layers(root == null ? block : root, s, intensity), offset);
            if (snow.getLayers() > target) {
                // creep (1.25.0): the sheltered cell downwind takes half of this cell's layers, look at it again soon
                if (shelteredSnow) wind().recheckDownwind(block, s);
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
            if (intensity == 0) return icicles().toStage(block, entry, IceStages.melt(now, stages));
            if (!searchIce) return false;
            int radius = passes().radius(block, s, intensity), max = TerrainPasses.maxRadius(block, s);
            // Ice inside its passes().radius (the usual case) is settled by the short search; only ice outside it pays the full one.
            if (!budget.maySearch(FrostBudget.bound(radius, s.searchBudget()))) {
                searchDeferred = true;
                return false;
            }
            var found = FrostBudget.meltDistance(block.getX(), block.getZ(), radius, max, s.searchBudget(), passes().shore(block, s));
            budget.searched(found.visited());
            // Missing/temporarily unloaded shore is not evidence to melt existing ice.
            IceStages.Stage next = IceStages.target(now, stages, found.distance(), radius, plugin.deepFreeze().brittleEdge());
            if (next != now) return icicles().toStage(block, entry, next);
        }
        return false;
    }
    boolean brittleOn() { return icicles().brittleOn(); }
    boolean iciclesOn(WinterSettings s) { return icicles().iciclesOn(s); }
    SnowCover.Result smooth(Block root, WinterSettings s, double intensity, boolean ramps) { return cover().smooth(root, s, intensity, ramps); }
    double edgeFactor(Block root, WinterSettings s) { return cover().edgeFactor(root, s); }
    public long raysTraced() { return wind().raysTraced(); }
    public long shelterReads() { return wind().shelterReads(); }
    boolean windOn(WinterSettings s) { return wind().windOn(s); }
    boolean sheltered(Block snow, WinterSettings s) { return wind().sheltered(snow, s); }
    public void placed(Block placed) { wind().placed(placed); }
    public int rechecksWaiting() { return wind().rechecksWaiting(); }
    boolean edit(Block b, String next, boolean formEvent) {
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
        if (rounds.settling()) waking().wakeSnowNear(op.key.world(), op.key.x(), op.key.z(), waking().snowReach());
    }
    private static ChunkKey chunk(Key key) {
        return new ChunkKey(key.world(), key.x() >> 4, key.z() >> 4);
    }
    /** Apply only recorded intents (recorded last tick); wind().recheck chunks, epoch, protection and block data for each. */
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
        if (snowForm && (!cover().snowSupportedAt(block, plugin.settings()) || TerrainCover.smallPlant(block.getType()) && !plugin.settings().vegetationSnow())) return;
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
        if (snowForm && (!cover().snowSupportedAt(block, plugin.settings()) || TerrainCover.smallPlant(block.getType()) && !plugin.settings().vegetationSnow())) return;
        block.setBlockData(Bukkit.createBlockData(after), false);
        // The original block is back: nothing is left to restore at this position (1.24.2).
        if (after.equals(entry.original())) journal.forget(key);
    }
    @Override public void close() {
        // An un-applied intent remains in its chunk's record for reconciliation on restart.
        journal.commit();
    }
}
