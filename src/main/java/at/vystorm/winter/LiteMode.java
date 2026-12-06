package at.vystorm.winter;

import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.storage.TrackedBlocks;
import at.vystorm.winter.storage.TrackedBlocks.ChunkId;
import at.vystorm.winter.storage.TrackedBlocks.Key;
import at.vystorm.winter.world.ChunkRecordStorage;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;

final class LiteMode implements WinterBootstrap.Mode, Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: "
            + "https://www.spigotmc.org/resources/vystorm-core.139848/";
    private static final ZoneId ZONE = ZoneId.of("Europe/Vienna");
    private static final SeasonCalendar CALENDAR = new SeasonCalendar(
            MonthDay.of(11, 15), MonthDay.of(12, 24), MonthDay.of(2, 1), MonthDay.of(3, 1));
    private final JavaPlugin plugin;
    private final TrackedBlocks records;
    private final LinkedHashMap<Chunk, Integer> columns = new LinkedHashMap<>();
    private final Map<Chunk, Integer> thawCursors = new HashMap<>();

    LiteMode(JavaPlugin plugin) {
        this.plugin = plugin;
        records = new TrackedBlocks(new ChunkRecordStorage(new NamespacedKey(plugin, "tracked")), null,
                UUID.randomUUID(), plugin.getLogger()::warning);
    }

    @Override public void onEnable() {
        plugin.getLogger().info(NOTICE);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (World world : plugin.getServer().getWorlds()) {
            if (eligible(world.getName(), world.getEnvironment()))
                for (Chunk chunk : world.getLoadedChunks()) columns.put(chunk, 0);
        }
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> tick(LocalDate.now(ZONE)), 1, 5);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    static boolean eligible(String name, World.Environment environment) {
        return name.equals("world") && environment == World.Environment.NORMAL;
    }

    @EventHandler public void load(ChunkLoadEvent event) {
        World world = event.getWorld();
        if (eligible(world.getName(), world.getEnvironment())) columns.putIfAbsent(event.getChunk(), 0);
    }

    @EventHandler public void unload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        columns.remove(chunk);
        thawCursors.remove(chunk);
        records.unload(id(chunk));
    }

    private static ChunkId id(Chunk chunk) {
        return new ChunkId(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
    }

    private static Key key(Block b) {
        return new Key(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void broken(BlockBreakEvent event) { release(event.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent event) { release(event.getBlock()); }

    private void release(Block block) {
        if (!columns.containsKey(block.getChunk())) return;
        records.load(id(block.getChunk()), null);
        records.release(key(block));
    }

    static double intensity(LocalDate date) {
        return CALENDAR.at(date).intensity();
    }

    static boolean covered(double intensity, int x, int z) {
        int hash = (x * 73428767) ^ (z * 912931);
        return (hash & 255) < intensity * 256;
    }

    void tick(LocalDate date) {
        if (columns.isEmpty()) return;
        double intensity = intensity(date);
        for (int visit = 0; visit < 16 && !columns.isEmpty(); visit++) {
            var next = columns.pollFirstEntry();
            Chunk chunk = next.getKey();
            if (!chunk.isLoaded()) {
                thawCursors.remove(chunk);
                records.unload(id(chunk));
                continue;
            }
            int column = next.getValue();
            columns.put(chunk, (column + 73) & 255);
            ChunkId id = id(chunk);
            records.load(id, null);
            reconcile(chunk, id, intensity);
            int x = chunk.getX() * 16 + (column & 15), z = chunk.getZ() * 16 + (column >> 4);
            if (!covered(intensity, x, z)) continue;
            World world = chunk.getWorld();
            Block ground = world.getHighestBlockAt(x, z, org.bukkit.HeightMap.WORLD_SURFACE);
            if (ground.getY() >= world.getMaxHeight() - 1 || ground.getType() == Material.SNOW) continue;
            Block target = ground.getRelative(BlockFace.UP);
            if (target.getType() != Material.AIR || records.get(key(target)) != null) continue;
            BlockData snow = Material.SNOW.createBlockData();
            if (snow.isSupported(target) && records.intent(key(target), target.getBlockData().getAsString(),
                    snow.getAsString()) != null) target.setBlockData(snow, false);
        }
    }

    private void reconcile(Chunk chunk, ChunkId id, double intensity) {
        int index = records.nextActive(id, thawCursors.getOrDefault(chunk, 0));
        if (index < 0) return;
        thawCursors.put(chunk, index + 1);
        Key key = records.keyAt(id, index);
        var entry = records.get(key);
        if (!entry.original().equals("minecraft:air") || !entry.expected().equals("minecraft:snow[layers=1]")) return;
        Block block = chunk.getWorld().getBlockAt(key.x(), key.y(), key.z());
        String current = block.getBlockData().getAsString();
        if (current.equals(entry.expected()) && !covered(intensity, key.x(), key.z())) {
            block.setType(Material.AIR, false);
        } else if (!current.equals(entry.original())) {
            if (!current.equals(entry.expected())) records.release(key);
            return;
        }
        records.forget(key);
        records.commit();
    }

    @Override public void onDisable() {
        columns.clear();
        thawCursors.clear();
    }
}
