package at.vystorm.winter.world;

import at.vystorm.winter.WinterSettings;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.Levelled;

/** The frost, snow and blizzard-boost passes of the terrain cycle and what they grow per column (snow cover, ice on shores). Server thread only. */
final class TerrainPasses {
    private final WinterTerrain t;

    TerrainPasses(WinterTerrain t) { this.t = t; }

    /** Extra snow columns asked by permanent blizzard zones (1.32.0), done inside the tick so they share its write. */
    private record Boost(BlizzardZones.Zone zone, int columns) {}

    private final ArrayDeque<Boost> boosts = new ArrayDeque<>();

    /** Most extra columns of all zones together per tick. */
    static final int BOOST_COLUMNS_PER_TICK = 256;

    /** A blizzard zone asks for {@code columns} extra snow columns inside it (its build-up rate per second). */
    public void boost(BlizzardZones.Zone zone, int columns) {
        if (columns > 0 && boosts.size() < 64) boosts.add(new Boost(zone, Math.min(columns, 64)));
    }

    void boostPass(WinterSettings s, boolean lays, boolean thaw) {
        if (!lays || thaw) { boosts.clear(); return; }
        int left = BOOST_COLUMNS_PER_TICK;
        Boost next;
        while (left > 0 && (next = boosts.poll()) != null) {
            BlizzardZones.Zone zone = next.zone();
            World world = Bukkit.getWorld(zone.world());
            if (world == null || !s.includes(world)) continue;
            for (int i = 0; i < next.columns() && left > 0; i++, left--) {
                double angle = t.boostRandom.nextDouble() * 2 * Math.PI, r = zone.radius() * Math.sqrt(t.boostRandom.nextDouble());
                int x = zone.x() + (int) Math.floor(Math.cos(angle) * r), z = zone.z() + (int) Math.floor(Math.sin(angle) * r);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                if (top.getY() < zone.minY() || top.getY() > zone.maxY()) continue;
                if (s.frost() && top.getType() == Material.WATER && ((Levelled) top.getBlockData()).getLevel() == 0) {
                    t.counted(freeze(top, s));
                    continue;
                }
                t.counted(t.cover().sample(top, s));
            }
        }
    }

    /**
     * Coastal frost: forms ice on still water near a shore and melts ice whose shore is now too far. Its own chunk
     * cursor, column limit and search cell budget; a search that does not fit this tick waits on the same column, so
     * no water column is skipped without being evaluated (a skipped column could phase-lock the round-robin cursor).
     */
    void frostPass(WinterSettings s, boolean reservedOnly, boolean lays, boolean thaw) {
        // The same walk as the snow (1.27.0): before, a record visit took (visits / 2) % records, so ice whose shore
        // went out of reach melted at about one cell per lap. Freezing keeps its columns: one new column per two visits.
        // 1.32.0: per world (its own season, a spot's or a blizzard zone's winter); each column asks its own place
        boolean freezing = lays && !thaw;
        t.frostRounds.run(t.timed(ChunkRounds.frost(t.budget, reservedOnly), reservedOnly ? WinterTerrain.FROST_TIME_SHARE : 1), true, new ChunkRounds.Chunks<>() {
            @Override public boolean loaded(WinterTerrain.ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return world != null && world.isChunkLoaded(ref.x(), ref.z());
            }
            @Override public int nextActive(WinterTerrain.ChunkKey ref, int from) {
                return t.journal.nextActive(WinterTerrain.id(ref), from);
            }
            @Override public boolean samples(WinterTerrain.ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return freezing && s.includes(world) && t.plugin.winterSomewhere(world);
            }
            @Override public int records(WinterTerrain.ChunkKey ref) {
                return t.journal.count(WinterTerrain.id(ref));
            }
            @Override public boolean pending(WinterTerrain.ChunkKey ref) {
                return t.pending.contains(ref);
            }
        }, new ChunkRounds.Work<>() {
            @Override public boolean record(WinterTerrain.ChunkKey ref, int index) {
                t.searchDeferred = false;
                t.incomplete = false;
                Key k = t.journal.keyAt(WinterTerrain.id(ref), index);
                if (k == null) return false;
                Block block = Bukkit.getWorld(ref.world()).getBlockAt(k.x(), k.y(), k.z());
                return t.counted(DeepFreeze.isIce(block.getType()) && t.reconcile(block, s, true));
            }
            @Override public boolean landscape(WinterTerrain.ChunkKey ref, int turn) {
                t.searchDeferred = false;
                t.incomplete = false;
                World world = Bukkit.getWorld(ref.world());
                int column = SnowDepth.column(ref.x(), ref.z(), turn / 2);
                int x = (ref.x()<<4) + (column & 15), z = (ref.z()<<4) + (column>>4);
                return t.counted(freeze(world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING), s));
            }
            @Override public boolean incomplete() {
                return t.incomplete;
            }
            @Override public boolean deferred() {
                return t.searchDeferred;
            }
        });
    }

    /**
     * One column per chunk visit ({@link ChunkRounds}): a record visit reconciles one tracked position, a landscape
     * column lays snow (winter) or grows plants (the rest of the year). Chunks with nothing to restore and nothing to
     * sample cost no column, given-up markers cost no visit (1.27.0).
     */
    void snowPass(WinterSettings s, boolean lays, boolean touches, boolean thaw, at.vystorm.winter.season.SeasonClock clock) {
        // 1.32.0: whether a world has work comes from its places (its own season, spots with own settings, blizzard
        // zones); each column then asks the season of its own place.
        t.rounds.run(t.timed(ChunkRounds.snow(t.budget), 1), touches, new ChunkRounds.Chunks<>() {
            @Override public boolean loaded(WinterTerrain.ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return world != null && world.isChunkLoaded(ref.x(), ref.z());
            }
            @Override public int nextActive(WinterTerrain.ChunkKey ref, int from) {
                return t.journal.nextActive(WinterTerrain.id(ref), from);
            }
            @Override public boolean samples(WinterTerrain.ChunkKey ref) {
                World world = Bukkit.getWorld(ref.world());
                return !thaw && s.includes(world) && (lays ? t.plugin.workSomewhere(world) : t.plugin.plantsSomewhere(world));
            }
            @Override public int records(WinterTerrain.ChunkKey ref) {
                return t.journal.count(WinterTerrain.id(ref));
            }
            @Override public boolean pending(WinterTerrain.ChunkKey ref) {
                return t.pending.contains(ref);
            }
        }, new ChunkRounds.Work<>() {
            @Override public boolean record(WinterTerrain.ChunkKey ref, int index) {
                t.incomplete = false;
                Key k = t.journal.keyAt(WinterTerrain.id(ref), index);
                return t.counted(k != null && t.reconcile(Bukkit.getWorld(ref.world()).getBlockAt(k.x(), k.y(), k.z()), s, false));
            }
            @Override public boolean landscape(WinterTerrain.ChunkKey ref, int turn) {
                t.incomplete = false;
                return t.counted(snowColumn(ref, turn));
            }
            @Override public boolean incomplete() {
                return t.incomplete;
            }
            private boolean snowColumn(WinterTerrain.ChunkKey ref, int turn) {
                World world = Bukkit.getWorld(ref.world());
                int column = SnowDepth.column(ref.x(), ref.z(), turn / 2);
                int x = (ref.x()<<4) + (column & 15), z = (ref.z()<<4) + (column>>4);
                Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                var local = t.localAt(world, x + 0.5, z + 0.5);
                if (!(lays && local.snowIntensity() > 0)) return local.plants() && local.intensity() <= 0 && grow(top, s, local);
                // Still water is the frost pass's work: a coast does not use up the snow's columns (1.24.2).
                if (s.frost() && top.getType() == Material.WATER && ((Levelled)top.getBlockData()).getLevel() == 0) {
                    t.budget.waterSkip();
                    return false;
                }
                return t.cover().sample(top, s) || t.wind().shelterSample(world, x, z, s);
            }
        });
    }

    /** Spring, summer and autumn on the highest ground only, so nothing under a roof or on farmland changes. Not journaled: the next season decides again. */
    private boolean grow(Block ground, WinterSettings s, at.vystorm.winter.season.SeasonRules.Local here) {
        if (ground.getY() + 2 >= ground.getWorld().getMaxHeight() || ground.getType() != Material.GRASS_BLOCK) return false;
        if (!t.allowed(ground.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(ground.getBiome()))) return false;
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

    int radius(Block b, WinterSettings s, double intensity) {
        int max = BiomeKeys.path(BiomeKeys.key(b.getBiome())).contains("ocean") ? s.oceanRadius() : s.inlandRadius();
        double uneven = 0.85 + Math.floorMod(Objects.hash(b.getX() / 3, b.getZ() / 3), 100) / 100.0 * 0.15;
        return (int)Math.floor(max * intensity * uneven);
    }

    static int maxRadius(Block b, WinterSettings s) {
        return BiomeKeys.path(BiomeKeys.key(b.getBiome())).contains("ocean") ? s.oceanRadius() : s.inlandRadius();
    }

    /** Ice on still water whose shore lies within the current radius; the search stops at that radius (1.24.2). */
    private boolean freeze(Block top, WinterSettings s) {
        if (top.getType() != Material.WATER || ((Levelled)top.getBlockData()).getLevel() != 0) return false;
        if (!t.allowed(top.getLocation()) || s.excludedBiomes().contains(BiomeKeys.key(top.getBiome()))) return false;
        int radius = radius(top, s, t.local(top).snowIntensity());
        if (radius < 1) return false;
        if (!t.budget.maySearch(FrostBudget.bound(radius, s.searchBudget()))) {
            t.searchDeferred = true;
            return false;
        }
        var found = FrostBudget.freezes(top.getX(), top.getZ(), radius, s.searchBudget(), shore(top, s));
        t.budget.searched(found.visited());
        if (found.distance() > 0 && found.distance() <= radius) return t.edit(top, t.icicles().freshIce(), true);
        return false;
    }

    FrostBudget.Surface shore(Block start, WinterSettings s) {
        World world = start.getWorld();
        int y = start.getY();
        return (x, z) -> {
            if (!world.isChunkLoaded(x>>4, z>>4)) return FrostBudget.Cell.UNKNOWN;
            Block b = world.getBlockAt(x, y, z);
            if (b.getType() == Material.WATER && ((Levelled)b.getBlockData()).getLevel() == 0 || DeepFreeze.isIce(b.getType()) && t.owned(b)) return FrostBudget.Cell.WATER;
            if (s.shores().contains(b.getType()) && y - 2 >= world.getMinHeight()
                    && s.shores().contains(world.getBlockAt(x, y - 1, z).getType()) && s.shores().contains(world.getBlockAt(x, y - 2, z).getType())) return FrostBudget.Cell.SHORE;
            return FrostBudget.Cell.BLOCKED;
        };
    }
}
