package at.vystorm.winter.world;

import static at.vystorm.winter.WinterFlags.Key.LAMPS;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.storage.LampStore;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;

/**
 * Christmas lights: glass blocks marked with {@code /winter lamp} change colour during the season. The colours are sent
 * only to nearby players; the world keeps the real glass, so nothing is left behind when the season ends.
 */
public final class WinterLamps implements Listener {
    public static final int MAX_LAMPS=4096, MAX_PER_PLAYER=512;
    private static final Material[] COLOURS={Material.RED_STAINED_GLASS,Material.LIME_STAINED_GLASS,Material.YELLOW_STAINED_GLASS,Material.LIGHT_BLUE_STAINED_GLASS,Material.ORANGE_STAINED_GLASS};
    private final WinterPlugin plugin;
    private final LampStore store;
    private long step;
    private final Set<Location> coloured = new HashSet<>();
    public WinterLamps(WinterPlugin plugin,LampStore store){this.plugin=plugin;this.store=store;}

    /** The colour index of a lamp in a cycle step; neighbours differ, so a tree twinkles instead of flashing as one. */
    public static int colour(int x,int y,int z,long step,int colours){
        return (int)Math.floorMod(x*31L+y*17L+z*13L+step,(long)colours);
    }
    /** How the colour cycle of the lamps is shared: {@code lamps.color-mode}. */
    public enum ColorMode {
        /** Every lamp follows one clock; the colour only depends on the position (the behaviour of 1.34.0 and older). */
        SYNC("sync"),
        /** Every lamp has its own start colour, speed and direction, fixed by its position. */
        PER_LAMP("per-lamp"),
        /** Lamps in the same chunk show the same colour, every chunk has its own start colour. */
        PER_CHUNK("per-chunk");
        private final String key;
        ColorMode(String key){this.key=key;}
        public String key(){return key;}
        /** An unknown or missing value means {@link #SYNC}, so a typo never changes how an existing server looks. */
        public static ColorMode parse(String value){
            if(value!=null)for(ColorMode mode:values())if(mode.key.equalsIgnoreCase(value.trim().replace('_','-')))return mode;
            return SYNC;
        }
    }
    private static long mix(long value){
        value^=value>>>33;value*=0xff51afd7ed558ccdL;value^=value>>>33;value*=0xc4ceb9fe1a85ec53L;value^=value>>>33;
        return value;
    }
    /** Fixed per position, so the colours do not change after a restart (never {@code hashCode}-based). */
    static long positionHash(int x,int y,int z){return mix(x*0x9E3779B97F4A7C15L+mix(y*0xC2B2AE3D27D4EB4FL+mix(z*0x165667B19E3779F9L+1)));}
    /** The colour index of a lamp at a cycle step in the given mode. */
    public static int colour(ColorMode mode,int x,int y,int z,long step,int colours){
        if(colours<=0)return 0;
        switch(mode){
            case PER_LAMP:{
                long h=positionHash(x,y,z);
                long speed=1+Math.floorMod(h>>>20,3L);              // 1, 2 or 3 colours per step
                long direction=((h>>>40)&1)==0?1:-1;
                return (int)Math.floorMod(Math.floorMod(h,(long)colours)+direction*speed*step,(long)colours);
            }
            case PER_CHUNK:
                return (int)Math.floorMod(Math.floorMod(positionHash(x>>4,0,z>>4),(long)colours)+step,(long)colours);
            default:
                return colour(x,y,z,step,colours);
        }
    }
    public static boolean lampMaterial(Material material){return material==Material.GLASS||material.name().endsWith("_STAINED_GLASS");}
    private static String key(Block b){return LampStore.key(b.getWorld().getUID(),b.getX(),b.getY(),b.getZ());}
    private double range(){return Math.clamp(plugin.runtimeConfig().getDouble("lamps.range",48),8,128);}
    /** {@code lamps.palette}: the glass colours the lamps cycle through; a bad or empty list gives the five Christmas colours. */
    List<Material> palette(){
        List<Material> out=new ArrayList<>();
        for(String name:plugin.runtimeConfig().getStringList("lamps.palette")){
            Material m=Material.matchMaterial(name==null?"":name.trim());
            if(m!=null&&lampMaterial(m))out.add(m);
        }
        return out.isEmpty()?List.of(COLOURS):out;
    }
    public int periodTicks(){return Math.clamp(plugin.runtimeConfig().getInt("lamps.period-ticks",20),5,200);}

    private record Corner(java.util.UUID world, int x, int y, int z, boolean add) {}
    private final java.util.Map<java.util.UUID, Corner> corners = new java.util.HashMap<>();

    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event) { corners.remove(event.getPlayer().getUniqueId()); }

    public void select(Player player, boolean add) {
        if (!plugin.runtimeConfig().getBoolean("lamps.enabled", true) || !player.hasPermission("winter.admin")) return;
        Block target = player.getTargetBlockExact(16);
        if (target == null) { plugin.lang().send(player, "lamp-not-glass"); return; }
        World world = target.getWorld();
        Corner first = corners.remove(player.getUniqueId());
        int x = target.getX(), y = target.getY(), z = target.getZ();
        if (first == null || first.add != add || !first.world.equals(world.getUID())) {
            corners.put(player.getUniqueId(), new Corner(world.getUID(), x, y, z, add));
            plugin.lang().send(player, "lamp-first");
            return;
        }
        long width = 1L + Math.abs(first.x - x), height = 1L + Math.abs(first.y - y), depth = 1L + Math.abs(first.z - z);
        if (width > 256 || height > 256 || depth > 256 || width * height * depth > 256) { plugin.lang().send(player, "lamp-bounds"); return; }
        Set<String> keys = new HashSet<>();
        List<Block> blocks = new ArrayList<>();
        for (int bx = Math.min(first.x, x); bx <= Math.max(first.x, x); bx++)
            for (int bz = Math.min(first.z, z); bz <= Math.max(first.z, z); bz++) {
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) { plugin.lang().send(player, "lamp-bounds"); return; }
                for (int by = Math.min(first.y, y); by <= Math.max(first.y, y); by++) {
                    Block block = world.getBlockAt(bx, by, bz);
                    String key = key(block);
                    if (add ? !store.has(key) && lampMaterial(block.getType()) : store.has(key)) {
                        keys.add(key);
                        blocks.add(block);
                    }
                }
            }
        if (add && store.size() + keys.size() > MAX_LAMPS) { plugin.lang().send(player, "lamp-full", "max", MAX_LAMPS); return; }
        int changed = store.change(keys, add);
        if (!add) blocks.forEach(this::restore);
        plugin.lang().send(player, "lamp-changed", "count", changed);
    }

    @EventHandler public void loaded(org.bukkit.event.world.ChunkLoadEvent event) {
        if (plugin.faulted()) return;
        var chunk = event.getChunk();
        Set<String> stale = new HashSet<>();
        for (String key : store.keys()) {
            var p = LampStore.parse(key);
            if (p != null && p.world().equals(event.getWorld().getUID()) && p.x() >> 4 == chunk.getX() && p.z() >> 4 == chunk.getZ()
                    && (p.y() < event.getWorld().getMinHeight() || p.y() >= event.getWorld().getMaxHeight()
                    || !lampMaterial(chunk.getBlock(p.x() & 15, p.y(), p.z() & 15).getType()))) stale.add(key);
        }
        if (stale.isEmpty()) return;
        try { plugin.getLogger().info("Removed " + store.change(stale, false) + " missing lamps in " + event.getWorld().getName()); }
        catch (RuntimeException failure) { plugin.storageFailure(failure); }
    }

    public void toggle(Player player){
        var lang=plugin.lang();
        if(!plugin.runtimeConfig().getBoolean("lamps.enabled",true)){lang.send(player,at.vystorm.winter.WinterSwitches.OFF_MESSAGE);return;}
        Block block=player.getTargetBlockExact(16);
        if(block==null||!lampMaterial(block.getType())){lang.send(player,"lamp-not-glass");return;}
        try{
            String key=key(block);
            if(store.has(key)){store.remove(key);restore(block);lang.send(player,"lamp-removed","count",store.size());}
            else if(store.size()>=MAX_LAMPS)lang.send(player,"lamp-full","max",MAX_LAMPS);
            else{store.add(key);lang.send(player,"lamp-added","count",store.size());}
        }catch(RuntimeException failure){plugin.storageFailure(failure);lang.send(player,"faulted");}
    }
    private void restore(Block block){
        for(Player p:block.getWorld().getPlayers())if(p.getLocation().distanceSquared(block.getLocation())<16384)p.sendBlockChange(block.getLocation(),block.getBlockData());
    }
    private record Lamp(Location location,int x,int y,int z){}
    private List<Lamp> loaded(boolean animate){
        List<Lamp> out=new ArrayList<>();
        for(String key:store.keys()){
            LampStore.Position p=LampStore.parse(key);
            if(p==null)continue;
            World world=Bukkit.getWorld(p.world());
            if(world==null||!world.isChunkLoaded(p.x()>>4,p.z()>>4))continue;
            if(!lampMaterial(world.getBlockAt(p.x(),p.y(),p.z()).getType()))continue;
            Location at = new Location(world, p.x(), p.y(), p.z());
            if (animate && !plugin.flags().allowed(LAMPS, null, at, false)) {
                if (coloured.remove(at)) restore(at.getBlock());
                continue;
            }
            out.add(new Lamp(at,p.x(),p.y(),p.z()));
        }
        return out;
    }
    public void tick(){
        boolean active=plugin.runtimeConfig().getBoolean("lamps.enabled",true)&&plugin.season().intensity()>0;
        if (!active) {
            if (!coloured.isEmpty()) loaded(false).forEach(l -> restore(l.location().getBlock()));
            coloured.clear();
            return;
        }
        step++;
        List<Lamp> lamps=loaded(true);
        coloured.clear();
        for (Lamp lamp : lamps) coloured.add(lamp.location());
        if(lamps.isEmpty())return;
        double max=range()*range();
        ColorMode mode=ColorMode.parse(plugin.runtimeConfig().getString("lamps.color-mode","sync"));
        List<Material> palette=palette();
        BlockData[] colours=new BlockData[palette.size()];
        for(int i=0;i<colours.length;i++)colours[i]=palette.get(i).createBlockData();
        for(Player player:Bukkit.getOnlinePlayers()){
            int sent=0;
            Location at=player.getLocation();
            for(Lamp lamp:lamps){
                if(sent>=MAX_PER_PLAYER)break;
                if(lamp.location().getWorld()!=at.getWorld()||lamp.location().distanceSquared(at)>max)continue;
                player.sendBlockChange(lamp.location(),colours[colour(mode,lamp.x(),lamp.y(),lamp.z(),step,colours.length)]);
                sent++;
            }
        }
    }
    /**
     * Block breaks go through Core's stages, so Core decides when they run among all Vystorm plugins. A broken lamp is
     * only forgotten: OBSERVE, the final outcome, never a cancelled event.
     */
    public void handleBlockEvents(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages stages){
        stages.handle(plugin.owner(),BlockBreakEvent.class,Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE,this::broken);
    }
    /** Stage OBSERVE, registered in {@link #handleBlockEvents}. */
    public void broken(BlockBreakEvent event){
        String key=key(event.getBlock());
        if(!store.has(key))return;
        try{store.remove(key);}catch(RuntimeException failure){plugin.storageFailure(failure);}
    }
}
