package at.vystorm.winter.world;

import Vystorm.vystorm_core.packet.ClientBiomesInterface;
import Vystorm.vystorm_core.visual.BlockPosition;
import at.vystorm.winter.WinterPlugin;
import java.util.*;
import java.util.stream.Collectors;
import org.bukkit.*;
import org.bukkit.entity.Player;

/**
 * Weather ownership is released on reload, thaw completion and disable.
 * <p>
 * Without season spots the plugin sets the world's weather and shows every player the whole world as a snowy biome.
 * While spots limit a world (1.24.1) the world's own weather is left alone: players inside a spot get the snowfall as
 * their personal weather and see only the spot cells as snowy biome; players outside see the normal biome and weather.
 */
public final class WinterWeather implements AutoCloseable {
    private record Previous(boolean storm,boolean thunder,int weather,int thunderDuration,int clear){ }
    private static final NamespacedKey SNOWY = NamespacedKey.minecraft("snowy_plains");
    private final WinterPlugin plugin;
    private final ClientBiomesInterface biomes;
    private final Map<UUID,Previous> saved=new HashMap<>();
    private final Map<UUID,Long> next=new HashMap<>();
    /** The plugin's snowfall decision per world, also while spots limit the world and its real weather is untouched. */
    private final Map<UUID,Boolean> snowing=new java.util.concurrent.ConcurrentHashMap<>();
    /** Players with a personal weather or a spot projection set by this plugin. */
    private final Set<UUID> personal=java.util.concurrent.ConcurrentHashMap.newKeySet(), projected=java.util.concurrent.ConcurrentHashMap.newKeySet();
    // Worlds where the storm supplied snowfall during an otherwise dry weather interval.
    private final Set<UUID> stormSnow = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean stormSnowDenied(Player player) {
        return stormSnow.contains(player.getWorld().getUID()) && !plugin.storms().allowedAt(player);
    }
    private boolean applying;
    private boolean fallbackLogged;
    /** @param biomes Core's client biome part, {@code api.packages().clientBiomes()} */
    public WinterWeather(WinterPlugin plugin, ClientBiomesInterface biomes){this.plugin=plugin;this.biomes=biomes;}
    public boolean applying(){return applying;}
    private record Pause(long until, UUID admin) {}
    private final Map<UUID, Pause> pauses = new java.util.concurrent.ConcurrentHashMap<>();

    public void pause(World world, int minutes, UUID admin) {
        restore(world);
        pauses.put(world.getUID(), new Pause(System.currentTimeMillis() + minutes * 60_000L, admin));
    }

    private boolean paused(World world, long now) {
        Pause pause = pauses.get(world.getUID());
        if (pause == null) return false;
        if (now < pause.until()) return true;
        pauses.remove(world.getUID());
        var sender = pause.admin() == null ? Bukkit.getConsoleSender() : Bukkit.getPlayer(pause.admin());
        plugin.lang().send(sender == null ? Bukkit.getConsoleSender() : sender, "weather-resumed", "world", world.getName());
        return false;
    }

    public boolean owns(World world){return saved.containsKey(world.getUID());}

    /** The personal weather a player gets: snowfall inside a spot while the plugin lets it snow there, otherwise none (the world weather). */
    public static WeatherType personalWeather(boolean limited, boolean inside, boolean snowing) {
        return limited && inside && snowing ? WeatherType.DOWNFALL : null;
    }

    /** True while the plugin lets it snow where this player is (used for the cold). */
    public boolean snowingFor(Player player){
        World world=player.getWorld();
        if (stormSnowDenied(player)) return false;
        if(!limited(world))return world.hasStorm()&&!plugin.noWinterAt(player);
        return plugin.winterAt(player)&&snowing.getOrDefault(world.getUID(),false);
    }

    /** Spots limit the world, or (1.32.0) only some spots or blizzard zones have winter, not the world itself. */
    private boolean limited(World world){return plugin.zones()!=null&&plugin.zones().limiting(world.getUID())||plugin.islandsOnly(world);}

    public void tick(){
        long now=System.currentTimeMillis();var s=plugin.settings();
        Set<String> excludedBiomes=s.excludedBiomes().stream()
                .map(key->key.contains(":")?key.toLowerCase(Locale.ROOT):key.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        for(World world:Bukkit.getWorlds()){
            UUID id=world.getUID();
            if(paused(world,now)||!s.weather()||!plugin.controls(world)){restore(world);stormSnow.remove(id);snowing.remove(id);next.remove(id);continue;}
            boolean forced=plugin.storms()!=null&&plugin.storms().active(world).isPresent();
            boolean limited=limited(world);
            if(limited)restore(world);   // the world keeps its own weather; spot players get theirs below
            else saved.computeIfAbsent(id,unused->new Previous(world.hasStorm(),world.isThundering(),world.getWeatherDuration(),world.getThunderDuration(),world.getClearWeatherDuration()));
            boolean current=snowing.getOrDefault(id,false);
            if (!forced && stormSnow.remove(id)) next.remove(id);
            if(now>=next.getOrDefault(id,0L)||(forced&&!current)){
                boolean ordinarySnow = now >= next.getOrDefault(id, 0L) && Math.random() < s.snowChance()*(plugin.locals()==null?plugin.season().intensity():Math.max(plugin.worldIntensity(world),plugin.islandsOnly(world)?1:0));
                if (forced && !ordinarySnow) stormSnow.add(id); else stormSnow.remove(id);
                current = forced || ordinarySnow;
                snowing.put(id,current);
                next.put(id,now+s.weatherSeconds()*1000L);
                if(!limited){applying=true;try{world.setStorm(current);world.setThundering(false);world.setWeatherDuration(s.weatherSeconds()*20+40);world.setClearWeatherDuration(current?0:s.weatherSeconds()*20+40);}finally{applying=false;}}
            }
        }
        java.util.concurrent.atomic.AtomicInteger particles=new java.util.concurrent.atomic.AtomicInteger();
        // Folia (1.36.0): each player's weather view on his own thread (at once on Paper)
        for(Player player:Bukkit.getOnlinePlayers())at.vystorm.winter.PlayerThreads.run(plugin,player,()->{
            if(view(player,s,excludedBiomes))fallbackParticles(player,s,particles);
        });
    }
    /** One player's weather and snow view; true when he gets snow particles instead of the client biome view. */
    private boolean view(Player player,at.vystorm.winter.WinterSettings s,Set<String> excludedBiomes){
        boolean fallback=false;
        {
            World world=player.getWorld();
            UUID pid=player.getUniqueId();
            boolean active=s.weather()&&plugin.controls(world)&&!pauses.containsKey(world.getUID());
            boolean limited=active&&limited(world);
            // A permanent blizzard zone always snows (1.32.0).
            boolean blizzard=active&&plugin.blizzardAt(player).isPresent();
            WeatherType personalWeather=active?personalWeather(limited,plugin.winterAt(player),blizzard||snowing.getOrDefault(world.getUID(),false)):null;
            if(blizzard&&!limited)personalWeather=WeatherType.DOWNFALL;
            // A spot (or world part) without winter inside a snowing world stays clear and keeps its own biome colours.
            boolean noWinterHere=active&&!limited&&plugin.noWinterAt(player);
            if(noWinterHere)personalWeather=WeatherType.CLEAR;
            if (active && (!limited || personalWeather != null) && stormSnowDenied(player))
                personalWeather = limited ? null : WeatherType.CLEAR;
            if(personalWeather!=null){
                if(player.getPlayerWeather()!=personalWeather)player.setPlayerWeather(personalWeather);
                personal.add(pid);
            }else if(personal.remove(pid))player.resetPlayerWeather();
            if(!active||noWinterHere){biomes.clear(plugin.owner(),player);unproject(player);return fallback;}
            if(limited){
                // No whole-world snow view: only the spot cells near the player turn snowy.
                biomes.clear(plugin.owner(),player);
                if(!s.packetSnow()){unproject(player);if(plugin.winterAt(player))fallback=true;return fallback;}
                Location at=player.getLocation();
                int ground=world.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4)?world.getHighestBlockYAt(at.getBlockX(),at.getBlockZ()):at.getBlockY();
                // 1.32.0: only spots and blizzard zones where it is winter turn snowy
                List<SnowZones.Spot> circles=plugin.locals()==null?List.copyOf(plugin.zones().spots().values()):plugin.locals().winterCircles(world.getUID());
                List<SnowZones.Cell> cells=SnowZones.projection(circles,world.getUID(),at.getX(),at.getZ(),Math.min(ground,at.getBlockY()),world.getMinHeight(),world.getMaxHeight());
                if(cells.isEmpty()){unproject(player);return fallback;}
                Map<BlockPosition,NamespacedKey> overlay=new HashMap<>();
                for(SnowZones.Cell c:cells)overlay.put(new BlockPosition(c.x(),c.y(),c.z()),SNOWY);
                if(biomes.project(plugin.owner(),player,overlay))projected.add(pid);
                else if(plugin.winterAt(player))fallback=true;
                return fallback;
            }
            unproject(player);
            if(s.packetSnow()){
                if(!biomes.snow(plugin.owner(),player,excludedBiomes)){
                    fallback=true;
                    if(!fallbackLogged){
                        plugin.getLogger().info("Client biome snow unavailable; using snow particles when weather.warm-biome-particles is enabled.");
                        fallbackLogged=true;
                    }
                }
            }else{
                biomes.clear(plugin.owner(),player);
                fallback=true;
            }
        }
        return fallback;
    }
    /** Use particles only when the optional client biome view is unavailable or disabled; at most 64 players a run. */
    private void fallbackParticles(Player player,at.vystorm.winter.WinterSettings s,java.util.concurrent.atomic.AtomicInteger count){
        if(!s.particles())return;
        {
            if(!snowingFor(player))return;
            if(count.getAndIncrement()>=64)return;
            World world=player.getWorld();
            Location p=player.getLocation();int x=p.getBlockX(),z=p.getBlockZ();
            if(world.isChunkLoaded(x>>4,z>>4)&&!s.excludedBiomes().contains(BiomeKeys.key(p.getBlock().getBiome()))&&world.getHighestBlockYAt(x,z)<=p.getY()+1)
                player.spawnParticle(Particle.SNOWFLAKE,p.clone().add(0,5,0),24,5,3,5,0.025);
        }
    }
    private void unproject(Player player){if(projected.remove(player.getUniqueId()))biomes.clearProjection(plugin.owner(),player);}
    private void restore(World world){
        Previous old=saved.remove(world.getUID());if(old==null)return;
        next.remove(world.getUID());snowing.remove(world.getUID());
        applying=true;try{world.setStorm(old.storm());world.setThundering(old.thunder());world.setWeatherDuration(old.weather());world.setThunderDuration(old.thunderDuration());world.setClearWeatherDuration(old.clear());}finally{applying=false;}
    }
    @Override public void close(){
        // Folia (1.36.0): the server stops plugins on its shutdown thread, which may not change weather or players;
        // the world keeps its current weather there
        boolean folia=plugin.regionThreaded();
        for(UUID id:List.copyOf(saved.keySet())){World world=Bukkit.getWorld(id);if(world!=null&&(!folia||Vystorm.vystorm_core.schedule.TaskGroup.ownsGlobal()))restore(world);}
        for(UUID id:personal){Player player=Bukkit.getPlayer(id);if(player!=null&&(!folia||Vystorm.vystorm_core.schedule.TaskGroup.owns(player)))player.resetPlayerWeather();}
        stormSnow.clear();personal.clear();projected.clear();saved.clear();next.clear();snowing.clear();biomes.release(plugin.owner());
    }
}
