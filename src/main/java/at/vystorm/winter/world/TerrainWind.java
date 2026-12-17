package at.vystorm.winter.world;

import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.type.Snow;

/** Wind-blown snow of the terrain pass (1.25.0): the shelter view of the world, the layer it adds under roof edges and canopies, the slow background cone over settled shelter and the early re-check after a placed block. Server thread only. */
final class TerrainWind {
    private final WinterTerrain t;

    TerrainWind(WinterTerrain t) { this.t = t; }

    // ---- wind-blown snow (1.25.0) -------------------------------------------------------------------------------------
    ShelterView shelterView;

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
        return t.plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.WIND_BLOWN);
    }

    /** The world as the wind sees it, caches cleared: one evaluation per call. */
    ShelterView shelterView(World world, WinterSettings s) {
        boolean leaves = s.windBlown().leavesBlock(), plants = s.vegetationSnow();
        if (shelterView == null || !world.getUID().equals(shelterWorld) || leaves != shelterLeaves || plants != shelterPlants) {
            if (shelterView != null) shelterReadsBefore += shelterView.reads();
            shelterView = new ShelterView(new ShelterView.Source() {
                public boolean chunkLoaded(int chunkX, int chunkZ) { return world.isChunkLoaded(chunkX, chunkZ); }
                public int heightmap(int x, int z) { return world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING); }
                public String material(int x, int y, int z) { return world.getBlockAt(x, y, z).getType().name(); }
                public boolean own(int x, int y, int z) { return t.owned(world.getBlockAt(x, y, z)); }
                public boolean takesSnow(int x, int y, int z) { return t.cover().groundSupportsSnow(world.getBlockAt(x, y, z), t.plugin.settings()); }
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
    boolean shelterSample(World world, int x, int z, WinterSettings s) {
        if (!t.windOn(s)) return false;
        if (!t.budget.mayTrace()) {
            // No rays left this tick: the column was not looked at by the wind, so the visit proves nothing (1.30.0).
            t.incomplete = true;
            return false;
        }
        WinterSettings.WindBlown wb = s.windBlown();
        ShelterView view = shelterView(world, s);
        if (!Shelter.candidate(view, x, z, wb.wind())) return false;
        double intensity = t.localAt(world, x + 0.5, z + 0.5).snowIntensity();
        if (intensity <= 0) return false;
        boolean resuming = resumeSurface != null && resumeSurface.world().equals(world.getUID())
                && resumeSurface.x() == x && resumeSurface.z() == z;
        int fromY = resuming ? resumeSurface.y() : Integer.MAX_VALUE;
        resumeSurface = null;
        for (int y : Shelter.surfaces(view, x, z, wb.maxHeight())) {
            if (y > fromY) continue;
            // A resumed visit may finish one surface before yielding, even on a very small time budget.
            if (!t.budget.mayTrace() || !resuming && !t.time.more(t.batch.size())) {
                if (s.timed()) resumeSurface = new Key(world.getUID(), x, y, z);
                t.incomplete = true;
                return false;
            }
            resuming = false;
            Block cell = world.getBlockAt(x, y, z);
            if (!t.allowed(cell.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(cell.getBiome()))) continue;
            if (cell.getType() == Material.SNOW && (!t.owned(cell) || !s.vegetationSnow() && t.cover().coveredPlant(cell))) continue;
            int current = cell.getType() == Material.SNOW ? ((Snow)cell.getBlockData()).getLayers() : 0;
            // Icicles (1.34.0) grow over the plugin's wind-blown snow at a roof edge.
            if (current > 0 && cell.getType() == Material.SNOW && t.icicles().icicle(world, view, x, y, z, s, intensity)) return true;
            if (current >= Math.min(8, wb.maxLayers())) continue;
            int target = shelterTarget(view, cell, s, intensity);
            if (current >= target) continue;
            Snow data = (Snow)Material.SNOW.createBlockData();
            data.setLayers(TerrainCover.smallPlant(cell.getType()) ? SnowDepth.FIRST_LAYERS : current + 1);
            return t.edit(cell, data.getAsString(), true);
        }
        return false;
    }

    Key resumeSurface;

    /** The snow lies below the column's highest blocking block (a roof or canopy over it), not on the open top. */
    boolean sheltered(Block snow, WinterSettings s) {
        World world = snow.getWorld();
        if (snow.getY() > world.getHighestBlockYAt(snow.getX(), snow.getZ(), HeightMap.MOTION_BLOCKING)) return false;
        boolean underRoof = snow.getY() < shelterView(world, s).height(snow.getX(), snow.getZ());
        if (underRoof && s.timed()) watchedShelter.add(WinterTerrain.key(snow));
        return underRoof;
    }

    // One background cone per 16 ticks across all loaded worlds (0.5 rays/tick).
    // Reconciliation re-registers a cell only while it is still our sheltered snow.
    final LinkedHashSet<Key> watchedShelter = new LinkedHashSet<>();

    private int shelterDelay;

    // Early re-check after a block was placed near sheltered snow: the positions wait here for the next ticks.
    final ArrayDeque<Key> recheck = new ArrayDeque<>();

    private final Set<Key> recheckQueued = new HashSet<>();

    /** At most this many positions wait for an early re-check; the normal reconcile still reaches the rest. */
    static final int RECHECK_LIMIT = 4096;

    /**
     * A player placed a block: tracked snow whose rays it may cross ({@link Shelter#mayShade}) is checked again within
     * the next ticks instead of at the next visit of the pass. Only record lookups here, no block reads.
     */
    public void placed(Block placed) {
        WinterSettings s = t.plugin.settings();
        if (s == null || !t.windOn(s)) return;
        World world = placed.getWorld();
        WindRay.Wind wind = s.windBlown().wind();
        Shelter.Shade shade = Shelter.Shade.of(wind);
        int reach = WindRay.horizontalReach(wind) + 2, px = placed.getX(), py = placed.getY(), pz = placed.getZ();
        Map<TrackedBlocks.ChunkId, Boolean> records = new HashMap<>();
        UUID id = world.getUID();
        for (int dz = -reach; dz <= reach; dz++) for (int dx = -reach; dx <= reach; dx++) {
            int x = px + dx, z = pz + dz;
            TrackedBlocks.ChunkId chunk = new TrackedBlocks.ChunkId(id, x >> 4, z >> 4);
            if (!records.computeIfAbsent(chunk, c -> t.journal.count(c) > 0)) continue;
            for (int y = py; y >= py - wind.maxHeight() && y > world.getMinHeight(); y--) {
                if (!shade.test(px, py, pz, x, y, z)) continue;
                Key key = new Key(id, x, y, z);
                var entry = t.journal.get(key);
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
    void recheckDownwind(Block block, WinterSettings s) {
        int[] up = Shelter.upwindStep(s.windBlown().wind());
        Key key = new Key(block.getWorld().getUID(), block.getX() - up[0], block.getY(), block.getZ() - up[1]);
        var entry = t.journal.get(key);
        if (entry == null || entry.released() || recheckQueued.size() >= RECHECK_LIMIT) return;
        if (recheckQueued.add(key)) recheck.addLast(key);
    }

    /** Positions waiting for an early re-check (tests, status). */
    public int rechecksWaiting() {
        return recheck.size();
    }

    /** Works through the early re-checks within the change and ray budgets; a position that still changes stays queued. */
    void drainRecheck(WinterSettings s) {
        if (!s.timed() || !t.windOn(s)) watchedShelter.clear();
        if (shelterDelay > 0) shelterDelay--;
        if (shelterDelay == 0 && !watchedShelter.isEmpty() && t.time.more(t.batch.size()) && t.budget.mayChange()) {
            Key key = watchedShelter.removeFirst();
            if (recheckQueued.add(key)) recheck.addLast(key);
            shelterDelay = 16;
        }
        int visits = Math.min(256, recheck.size());
        while (visits-- > 0 && t.budget.mayChange() && t.budget.mayTrace() && t.time.more(t.batch.size())) {
            Key key = recheck.pollFirst();
            recheckQueued.remove(key);
            World world = Bukkit.getWorld(key.world());
            if (world == null || !world.isChunkLoaded(key.x() >> 4, key.z() >> 4)) continue;
            Block block = world.getBlockAt(key.x(), key.y(), key.z());
            if (block.getType() != Material.SNOW) continue;
            if (t.reconcile(block, s, false)) {
                t.budget.changed();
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
    int shelterTarget(ShelterView view, Block cell, WinterSettings s, double intensity) {
        if (intensity <= 0) return 0;
        int depth = s.terrain().cover() == SnowCover.Mode.SMOOTH ? t.smooth(cell, s, intensity, false).base()
                : SnowDepth.target(s.layers(), intensity, cell.getX(), cell.getZ(), s.driftStrength(), t.edgeFactor(cell, s));
        if (depth <= 0) return 0;
        t.budget.traced(WindRay.CONE_RAYS);
        raysTraced += WindRay.CONE_RAYS;
        return Shelter.target(view, cell.getX(), cell.getY(), cell.getZ(), s.windBlown().wind(), depth, s.windBlown().maxLayers());
    }
}
