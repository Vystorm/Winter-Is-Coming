package at.vystorm.winter.world;

import static at.vystorm.winter.WinterFlags.Key.COLD;

import at.vystorm.winter.WinterPlugin;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.Lightable;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Main-thread player loop: winter cold outside, warmth near fire and indoors, shown as vanilla frost. */
public final class WinterCold implements AutoCloseable {
    static final double SECONDS_PER_TICK=0.5;
    private final WinterPlugin plugin;
    private final Vystorm.vystorm_core.compat.PlatformCompatInterface platform;
    // Folia (1.36.0): written from each player's own thread
    private final Map<UUID,Double> levels=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID,Double> reserves=new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> warned=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<UUID> recovering = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> disconnected = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players who wear the Freezing effect the cold gave them (1.34.0, Minecraft 26.4). */
    private final Set<UUID> freezing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Ticks of one Freezing effect; the loop renews it every 10 ticks while the player stays frozen. */
    static final int FREEZING_TICKS = 60;
    private int ticks;
    /** @param platform Core's platform part, {@code api.compat().platform()} */
    public WinterCold(WinterPlugin plugin, Vystorm.vystorm_core.compat.PlatformCompatInterface platform){this.plugin=plugin;this.platform=platform;}

    /** Runs every 10 ticks. */
    public void tick(){
        ColdModel.Settings s=plugin.cold();
        ticks++;
        long now = System.currentTimeMillis();
        disconnected.entrySet().removeIf(entry -> {
            if (now < entry.getValue()) return false;
            reserves.remove(entry.getKey());
            return true;
        });
        for(Player player:Bukkit.getOnlinePlayers())at.vystorm.winter.PlayerThreads.run(plugin,player,()->tick(player,s));
    }

    /** One player's cold, on his own thread (Folia; at once on Paper). */
    private void tick(Player player, ColdModel.Settings s){
        {
            UUID id=player.getUniqueId();
            disconnected.remove(id);
            double level=levels.getOrDefault(id,0.0);
            World world=player.getWorld();
            // 1.32.0: the season of this place decides (world, spot or blizzard zone): its cold switch, strength and phase
            var here=local(player);
            var blizzard=plugin.blizzardAt(player).orElse(null);
            boolean eligible=s.enabled()&&plugin.winterAt(player)&&here.cold()&&!"THAW".equals(here.phase())&&!player.isDead()&&!inPowderSnow(player)
                    &&(player.getGameMode()==GameMode.SURVIVAL||player.getGameMode()==GameMode.ADVENTURE)
                    &&!plugin.settings().excludedBiomes().contains(BiomeKeys.key(player.getLocation().getBlock().getBiome()));
            if(!eligible || !plugin.flags().allowed(COLD, player, player.getLocation(), false)){
                release(player);
                return;
            }
            ColdModel.Exposure exposure=exposure(player,s);
            double rate=ColdModel.perSecond(exposure,s,here.intensity()*here.coldStrength(),ColdModel.night(world.getTime()),
                    plugin.snowingAt(player),player.isInWater(),ColdModel.protection(leather(player),handWarmer(player,s)));
            if(exposure==ColdModel.Exposure.OUTSIDE&&rate>0&&plugin.storms()!=null)rate*=plugin.storms().coldFactor(player);
            if(exposure==ColdModel.Exposure.OUTSIDE&&rate>0&&blizzard!=null)rate*=blizzard.strength().coldFactor();
            ColdModel.Settings shown=blizzard!=null&&blizzard.strength().damage()&&!s.damage()?withDamage(s):s;
            double stored=reserve(id);
            WarmthReserve.Step step=WarmthReserve.step(stored,level,exposure,rate,SECONDS_PER_TICK,plugin.reserve());
            if(step.reserve()>0)reserves.put(id,step.reserve());else reserves.remove(id);
            if(s.warnings()&&plugin.reserve().enabled()){
                if(stored<plugin.reserve().durationSeconds()&&step.reserve()>=plugin.reserve().durationSeconds())
                    plugin.lang().actionBar(player,"warmth-ready","seconds",(int)Math.ceil(step.reserve()));
                else if(stored>0&&step.reserve()==0)plugin.lang().actionBar(player,"warmth-empty");
            }
            double next=step.cold();
            if (exposure != ColdModel.Exposure.WARM) recovering.remove(id);
            if(next<=0){
                if (recovering.remove(id) && s.warnings()) plugin.lang().actionBar(player,"recovery-complete");
                if(level>0)clearCold(player);
                return;
            }
            levels.put(id,next);
            if(freezingEffect(next,shown,exposure)){
                // 1.34.0 (Minecraft 26.4): vanilla's Freezing effect takes over the frost, the shivering and the damage.
                if(freezing.add(id))platform.lockFreezeTicks(player, false);
                var type=DeepFreeze.freezing();
                var current=player.getPotionEffect(type);
                if(current==null||current.getDuration()<FREEZING_TICKS-10)
                    player.addPotionEffect(new org.bukkit.potion.PotionEffect(type,FREEZING_TICKS,0,false,true,true));
            }else{
                endFreezing(player);
                platform.lockFreezeTicks(player, true);
                platform.setFreezeTicks(player, ColdModel.freezeTicks(next,shown));
            }
            if(s.warnings()){
                if(next>=0.5&&warned.add(id))plugin.lang().actionBar(player,"cold-warning");
                else if(exposure==ColdModel.Exposure.WARM&&level>0&&recovering.add(id))plugin.lang().actionBar(player,"cold-warming");
            }
            // Visible breath every two seconds once noticeably cold.
            if(s.breath()&&next>=0.15&&Math.floorMod(ticks+id.hashCode(),4)==0){
                Location mouth=player.getEyeLocation().add(player.getLocation().getDirection().multiply(0.35)).add(0,-0.12,0);
                world.spawnParticle(Particle.CLOUD,mouth,2,0.03,0.02,0.03,0.006);
            }
        }
    }

    /** Fully frozen with freeze damage on, outside the warmth, on a server with the Freezing effect and its switch on. */
    boolean freezingEffect(double level,ColdModel.Settings shown,ColdModel.Exposure exposure){
        return level>=1&&shown.damage()&&exposure!=ColdModel.Exposure.WARM&&DeepFreeze.freezing()!=null
                &&plugin.switches().on(at.vystorm.winter.WinterSwitches.Feature.FREEZING_EFFECT);
    }

    /** Takes back the Freezing effect the cold gave; a longer one from a potion or an arrow stays. */
    private void endFreezing(Player player){
        if(!freezing.remove(player.getUniqueId()))return;
        var type=DeepFreeze.freezing();
        if(type==null)return;
        var now=player.getPotionEffect(type);
        if(now!=null&&now.getAmplifier()==0&&now.getDuration()<=FREEZING_TICKS)player.removePotionEffect(type);
    }

    /** True while the cold keeps the Freezing effect on this player. */
    public boolean freezing(UUID player){return freezing.contains(player);}

    /** The season where the player stands; the global season while the plugin has no places (tests, early start). */
    private at.vystorm.winter.season.SeasonRules.Local local(Player player){
        if(plugin.locals()!=null){
            var here=plugin.localAt(player.getLocation());
            if(here!=null)return here;
        }
        var global=plugin.season();
        double intensity=global==null?0:global.intensity();
        return new at.vystorm.winter.season.SeasonRules.Local(at.vystorm.winter.season.SeasonClock.Season.WINTER,0.5,intensity,
                global==null?"OFF":global.phase(),false,intensity,true,1);
    }

    /** The same cold settings with freeze damage on: a blizzard zone with damage (1.32.0). */
    static ColdModel.Settings withDamage(ColdModel.Settings s){
        return new ColdModel.Settings(s.enabled(),s.maxFrost(),true,s.warmRadius(),s.minutesToFreeze(),s.breath(),s.warnings(),s.warmFood(),s.handWarmers());
    }

    static ColdModel.Exposure exposure(Player player,ColdModel.Settings s){
        Location at=player.getLocation();World world=player.getWorld();
        int r=s.warmRadius(),x=at.getBlockX(),y=at.getBlockY(),z=at.getBlockZ();
        for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(!world.isChunkLoaded((x+dx)>>4,(z+dz)>>4))continue;
            for(int dy=-2;dy<=2;dy++){
                int by=y+dy;if(by<world.getMinHeight()||by>=world.getMaxHeight())continue;
                Block block=world.getBlockAt(x+dx,by,z+dz);
                Material type=block.getType();
                if(type.isAir()||type==Material.STONE||type==Material.DIRT||type==Material.GRASS_BLOCK)continue;
                boolean lit=block.getBlockData() instanceof Lightable light&&light.isLit();
                if(ColdModel.warms(type,lit))return ColdModel.Exposure.WARM;
            }
        }
        // Roofed or deep underground: the head position no longer sees much sky.
        return world.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING) > player.getEyeLocation().getBlockY()
                || player.getEyeLocation().getBlock().getLightFromSky()<12?ColdModel.Exposure.SHELTERED:ColdModel.Exposure.OUTSIDE;
    }

    /** Vanilla handles powder snow freezing itself; stay out of its way there. */
    private static boolean inPowderSnow(Player player){
        return player.getLocation().getBlock().getType()==Material.POWDER_SNOW||player.getEyeLocation().getBlock().getType()==Material.POWDER_SNOW;
    }

    static int leather(Player player){
        int count=0;
        for(ItemStack item:player.getInventory().getArmorContents()){
            if(item==null)continue;
            switch(item.getType()){
                case LEATHER_HELMET,LEATHER_CHESTPLATE,LEATHER_LEGGINGS,LEATHER_BOOTS->count++;
                default->{}
            }
        }
        return count;
    }

    /** A lantern (cold.hand-warmers) in either hand blocks as much cold as one leather piece. */
    static boolean handWarmer(Player player,ColdModel.Settings s){
        if(s.handWarmers().isEmpty())return false;
        return s.handWarmers().contains(player.getInventory().getItemInMainHand().getType())
                ||s.handWarmers().contains(player.getInventory().getItemInOffHand().getType());
    }

    public double reserve(UUID player){return reserves.getOrDefault(player,0.0);}

    /** Equipment-only inspection for the personal warmth command; does not scan terrain or change cold. */
    public int protection(Player player){return ColdModel.protection(leather(player),handWarmer(player,plugin.cold()));}

    public double level(UUID player){return levels.getOrDefault(player,0.0);}

    /** A hot stew or soup takes away part of the cold; the next loop tick updates the frost overlay. */
    public void ate(Player player,Material food){
        ColdModel.Settings s=plugin.cold();
        UUID id=player.getUniqueId();
        Double level=levels.get(id);
        if(level==null||!s.enabled()||s.warmFood()<=0||!ColdModel.warmFood(food))return;
        if (!plugin.flags().allowed(COLD, player, player.getLocation(), false)) { release(player); return; }
        double next=ColdModel.afterFood(level,food,s);
        if(next<=0)clearCold(player);
        else{levels.put(id,next);platform.setFreezeTicks(player, ColdModel.freezeTicks(next,s));if(next<0.5)warned.remove(id);}
        if(s.warnings())plugin.lang().actionBar(player,"cold-food");
    }

    /** A snowball hit adds a little cold; the next loop tick checks eligibility and updates the frost overlay. */
    public void chill(Player player,double amount){
        ColdModel.Settings s=plugin.cold();
        var here=local(player);
        if(!s.enabled()||amount<=0||!plugin.winterAt(player)||!here.cold()||"THAW".equals(here.phase())||inPowderSnow(player)
                ||(player.getGameMode()!=GameMode.SURVIVAL&&player.getGameMode()!=GameMode.ADVENTURE))return;
        UUID id=player.getUniqueId();
        if (!plugin.flags().allowed(COLD, player, player.getLocation(), false)) return;
        // Leather keeps the snow out just like it blocks the cold.
        double gain=amount*Math.max(0,1-0.25*leather(player));
        if(gain>0)levels.put(id,ColdModel.step(levels.getOrDefault(id,0.0),gain,1));
    }

    /** Hands freeze ticks back to vanilla. */
    public void disconnected(Player player) {
        UUID id = player.getUniqueId();
        if (reserves.containsKey(id)) disconnected.put(id, System.currentTimeMillis() + 300_000);
        clearCold(player);
    }
    public void release(Player player){reserves.remove(player.getUniqueId());clearCold(player);}

    private void clearCold(Player player){
        UUID id=player.getUniqueId();
        endFreezing(player);
        if(levels.remove(id)!=null){platform.setFreezeTicks(player, 0);platform.lockFreezeTicks(player, false);}
        warned.remove(id);
        recovering.remove(id);
    }

    @Override public void close(){
        // Folia (1.36.0): only players the stopping thread may touch
        for(Player player:Bukkit.getOnlinePlayers())if(!plugin.regionThreaded()||Vystorm.vystorm_core.schedule.TaskGroup.owns(player))release(player);
        levels.clear();warned.clear();reserves.clear();recovering.clear();disconnected.clear();freezing.clear();
    }
}
