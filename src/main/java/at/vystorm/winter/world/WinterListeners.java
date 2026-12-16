package at.vystorm.winter.world;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.vystorm.winter.WinterPlugin;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.weather.*;
import org.bukkit.event.world.*;

/** Event gates are synchronous; ignore previously cancelled actions and preserve foreign protection. */
public final class WinterListeners implements Listener {
    private final WinterPlugin plugin;
    private final WinterTerrain terrain;
    public WinterListeners(WinterPlugin plugin,WinterTerrain terrain){this.plugin=plugin;this.terrain=terrain;}
    // Folia (1.36.0): the snow engine is off, its chunk records are not loaded
    @EventHandler public void load(ChunkLoadEvent event){if(!plugin.regionThreaded())terrain.load(event.getChunk());}
    /** The chunk record is stored in the chunk already (1.24.2); the chunk leaves the memory. */
    @EventHandler(priority=EventPriority.MONITOR) public void unload(ChunkUnloadEvent event){if(!plugin.regionThreaded())terrain.unload(event.getChunk());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void unloadWorld(WorldUnloadEvent event){if(!plugin.regionThreaded())terrain.unloadWorld(event.getWorld());}
    @EventHandler public void join(PlayerJoinEvent event){plugin.gifts().reconnected(event.getPlayer());}
    public Listener coldQuitListener() {
        return new Listener() {
            @EventHandler public void quit(PlayerQuitEvent event){if(plugin.coldLoop()!=null)plugin.coldLoop().disconnected(event.getPlayer());}
        };
    }
    public Listener mealListener() {
        return new Listener() {
            @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void eat(PlayerItemConsumeEvent event){
                if(plugin.coldLoop()!=null)plugin.coldLoop().ate(event.getPlayer(),event.getItem().getType());
                if(plugin.missions()!=null && java.util.Set.of(Material.MUSHROOM_STEW,Material.RABBIT_STEW,Material.BEETROOT_SOUP,Material.SUSPICIOUS_STEW).contains(event.getItem().getType()))
                    plugin.missions().contribute(event.getPlayer(),at.vystorm.winter.CommunityMissions.Objective.HOT_MEAL);
            }
        };
    }
    /** Stage ADJUST, registered in {@link #handleTerrainEvents}. */
    public void form(BlockFormEvent e){
        Material type = e.getNewState().getType();
        if ((type == Material.SNOW || type == Material.ICE) && !terrain.applying()
                && plugin.controls(e.getBlock().getWorld()) && !terrain.unmanagedFormation(e.getBlock(), type)) e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void fade(BlockFadeEvent e){
        Block b=e.getBlock();
        if(!terrain.owned(b))return;
        // Icicles (1.34.0) melt next to a light as in vanilla; the record lets the position go by itself.
        if(DeepFreeze.isIcicle(b.getType()))return;
        // Brittle ice (1.34.0) cracks under mobs without an entity event too; where it would melt away it becomes water.
        if(DeepFreeze.isBrittleIce(b.getType())){
            if(DeepFreeze.isBrittleIce(e.getNewState().getType()))return;
            e.setCancelled(true);
            terrain.breakBrittle(b);
            return;
        }
        e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void physics(BlockPhysicsEvent e){
        if(e.getBlock().getType()==Material.SNOW&&terrain.owned(e.getBlock()))e.setCancelled(true);
        // An icicle of the plugin never falls as a block (it would drop an item): it goes back to air when its roof goes.
        else if(DeepFreeze.isIcicle(e.getBlock().getType())&&terrain.owned(e.getBlock())){
            e.setCancelled(true);
            terrain.icicleSupport(e.getBlock());
        }
    }
    /**
     * The events that could change the plugin's own snow go through Core's stages. Keeping owned snow from melting,
     * falling, being flooded, moved by pistons, changed by entities or blown up only denies: PROTECT, before every
     * feature of another plugin. Refusing vanilla snow and ice in a winter world is a rule of the plugin: ADJUST. None
     * of them sees a cancelled event.
     */
    public void handleTerrainEvents(EventStages stages){
        stages.handle(plugin.owner(),BlockFormEvent.class,EventStage.ADJUST,this::form);
        stages.handle(plugin.owner(),BlockFadeEvent.class,EventStage.PROTECT,this::fade);
        stages.handle(plugin.owner(),BlockPhysicsEvent.class,EventStage.PROTECT,this::physics);
        stages.handle(plugin.owner(),BlockFromToEvent.class,EventStage.PROTECT,this::flow);
        stages.handle(plugin.owner(),BlockFromToEvent.class,EventStage.FINISH,(BlockFromToEvent e) -> {
            Block target = e.getToBlock();
            if (terrain.temporarySnow(target) && !terrain.restoreForMovement(target)) e.setCancelled(true);
        });
        stages.handle(plugin.owner(),EntityChangeBlockEvent.class,EventStage.PROTECT,this::entity);
        stages.handle(plugin.owner(),EntityExplodeEvent.class,EventStage.PROTECT,(EntityExplodeEvent e)->explode(e));
        stages.handle(plugin.owner(),BlockExplodeEvent.class,EventStage.PROTECT,(BlockExplodeEvent e)->explode(e));
        stages.handle(plugin.owner(),BlockPistonExtendEvent.class,EventStage.PROTECT,this::extend);
        stages.handle(plugin.owner(),BlockPistonRetractEvent.class,EventStage.PROTECT,this::retract);
        stages.handle(plugin.owner(),BlockPistonExtendEvent.class,EventStage.FINISH,(BlockPistonExtendEvent e) -> restoreAbove(e, e.getBlocks()));
        stages.handle(plugin.owner(),BlockPistonRetractEvent.class,EventStage.FINISH,(BlockPistonRetractEvent e) -> restoreAbove(e, e.getBlocks()));
    }
    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins.
     * Breaking is FINISH: after every protection and feature the plugin takes its own snow away without drops, at the
     * same Bukkit priority (HIGHEST) as before. Placing only releases the spot: OBSERVE. Neither sees a cancelled event.
     */
    public void handleBlockEvents(EventStages stages){
        stages.handle(plugin.owner(),BlockBreakEvent.class,EventStage.FINISH,this::breakBlock);
        stages.handle(plugin.owner(),BlockPlaceEvent.class,EventStage.OBSERVE,this::place);
    }
    /** Stage FINISH, registered in {@link #handleBlockEvents}. */
    public void breakBlock(BlockBreakEvent e){
        if(terrain.owned(e.getBlock())){
            Material cover = e.getBlock().getType();
            e.setCancelled(true);
            terrain.clear(e.getBlock());
            if (cover == Material.SNOW || cover == Material.ICE) {
                String tool = e.getPlayer().getInventory().getItemInMainHand().getType().name();
                if (cover == Material.SNOW && tool.endsWith("_SHOVEL") || cover == Material.ICE && tool.endsWith("_PICKAXE"))
                    plugin.harvestHint(e.getPlayer());
            }
        }
        else { terrain.playerChanged(e.getBlock()); terrain.release(e.getBlock()); }
        // The plugin's icicles under the broken block go with it, without drops (1.34.0).
        terrain.clearIciclesBelow(e.getBlock());
        // Remove unsupported artificial snow before the support disappears; never create free drops.
        Block above=e.getBlock().getRelative(org.bukkit.block.BlockFace.UP);
        if(!e.isCancelled()&&above.getType()==Material.SNOW&&terrain.owned(above))terrain.clear(above);
        // Snow-free halo around the broken block (1.28.0); the plugin's own snow (shovelling) is its own rule.
        if(!e.isCancelled())plugin.builtNear(e.getPlayer(),e.getBlock(),false);
    }
    /**
     * Stage OBSERVE, registered in {@link #handleBlockEvents}: releases the spot; sheltered snow whose wind the new block
     * may block is checked again soon (1.25.0); the plugin's snow under the block stays and a snow-free halo starts (1.28.0).
     */
    public void place(BlockPlaceEvent e){terrain.playerChanged(e.getBlock());terrain.release(e.getBlock());terrain.placed(e.getBlock());plugin.builtNear(e.getPlayer(),e.getBlock(),true);}
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void flow(BlockFromToEvent e){if(terrain.owned(e.getToBlock()) && !terrain.temporarySnow(e.getToBlock()))e.setCancelled(true);}
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void entity(EntityChangeBlockEvent e){
        if(!terrain.owned(e.getBlock()))return;
        // Brittle ice of the plugin (1.34.0) cracks under players and mobs like in vanilla; where vanilla would break it
        // to air, it breaks into the water it was frozen from.
        if(DeepFreeze.isBrittleIce(e.getBlock().getType())){
            if(DeepFreeze.isBrittleIce(e.getTo()))return;
            e.setCancelled(true);
            terrain.breakBrittle(e.getBlock());
            return;
        }
        e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void explode(EntityExplodeEvent e){e.blockList().removeIf(this::protectedExplosion);}
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void explode(BlockExplodeEvent e){e.blockList().removeIf(this::protectedExplosion);}
    private boolean protectedExplosion(Block b){return terrain.owned(b)||terrain.owned(b.getRelative(org.bukkit.block.BlockFace.UP));}
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    private boolean protectedAbove(Block block) {
        Block above = block.getRelative(org.bukkit.block.BlockFace.UP);
        return terrain.owned(above) && !terrain.temporarySnow(above);
    }
    private void restoreAbove(Cancellable event, java.util.List<Block> moved) {
        for (Block block : moved) {
            Block above = block.getRelative(org.bukkit.block.BlockFace.UP);
            if (terrain.temporarySnow(above) && !terrain.restoreForMovement(above)) { event.setCancelled(true); return; }
        }
    }
    public void extend(BlockPistonExtendEvent e){
        if(e.getBlocks().stream().anyMatch(b->terrain.owned(b)||terrain.owned(b.getRelative(e.getDirection()))||protectedAbove(b)))e.setCancelled(true);
    }
    /** Stage PROTECT, registered in {@link #handleTerrainEvents}. */
    public void retract(BlockPistonRetractEvent e){
        if(e.getBlocks().stream().anyMatch(b->terrain.owned(b)||terrain.owned(b.getRelative(e.getDirection()))||protectedAbove(b)))e.setCancelled(true);
    }
    /**
     * 1.30.0: a chunk with nothing left to do is not visited again until something changes there. These handlers only
     * report changes that really happened (OBSERVE, never a cancelled event) to the terrain, which gives that chunk and
     * its neighbours work again. Break and place reach the terrain through clear/release already.
     */
    public void handleChangeEvents(EventStages stages){
        stages.handle(plugin.owner(),BlockBurnEvent.class,EventStage.OBSERVE,(BlockBurnEvent e)->terrain.changed(e.getBlock(),Material.AIR));
        stages.handle(plugin.owner(),BlockIgniteEvent.class,EventStage.OBSERVE,(BlockIgniteEvent e)->terrain.changed(e.getBlock(),Material.FIRE));
        stages.handle(plugin.owner(),BlockFromToEvent.class,EventStage.OBSERVE,(BlockFromToEvent e)->terrain.changed(e.getToBlock(),null));
        stages.handle(plugin.owner(),EntityChangeBlockEvent.class,EventStage.OBSERVE,(EntityChangeBlockEvent e)->terrain.changed(e.getBlock(),e.getTo()));
        stages.handle(plugin.owner(),EntityExplodeEvent.class,EventStage.OBSERVE,(EntityExplodeEvent e)->{for(Block b:e.blockList())terrain.changed(b,Material.AIR);});
        stages.handle(plugin.owner(),BlockExplodeEvent.class,EventStage.OBSERVE,(BlockExplodeEvent e)->{for(Block b:e.blockList())terrain.changed(b,Material.AIR);});
        stages.handle(plugin.owner(),BlockPistonExtendEvent.class,EventStage.OBSERVE,(BlockPistonExtendEvent e)->moved(e.getBlock(),e.getBlocks(),e.getDirection()));
        stages.handle(plugin.owner(),BlockPistonRetractEvent.class,EventStage.OBSERVE,(BlockPistonRetractEvent e)->moved(e.getBlock(),e.getBlocks(),e.getDirection()));
        stages.handle(plugin.owner(),BlockFadeEvent.class,EventStage.OBSERVE,(BlockFadeEvent e)->terrain.changed(e.getBlock(),e.getNewState().getType()));
        stages.handle(plugin.owner(),BlockFormEvent.class,EventStage.OBSERVE,(BlockFormEvent e)->{if(!terrain.applying())terrain.changed(e.getBlock(),e.getNewState().getType());});
        stages.handle(plugin.owner(),BlockGrowEvent.class,EventStage.OBSERVE,(BlockGrowEvent e)->grow(e));
        stages.handle(plugin.owner(),BlockSpreadEvent.class,EventStage.OBSERVE,(BlockSpreadEvent e)->spread(e));
        stages.handle(plugin.owner(),StructureGrowEvent.class,EventStage.OBSERVE,(StructureGrowEvent e)->structure(e));
        stages.handle(plugin.owner(),BlockFertilizeEvent.class,EventStage.OBSERVE,(BlockFertilizeEvent e)->fertilize(e));
        stages.handle(plugin.owner(),LeavesDecayEvent.class,EventStage.OBSERVE,(LeavesDecayEvent e)->decay(e));
        stages.handle(plugin.owner(),SpongeAbsorbEvent.class,EventStage.OBSERVE,(SpongeAbsorbEvent e)->sponge(e));
        stages.handle(plugin.owner(),FluidLevelChangeEvent.class,EventStage.OBSERVE,(FluidLevelChangeEvent e)->fluid(e));
        stages.handle(plugin.owner(),PlayerBucketEmptyEvent.class,EventStage.OBSERVE,(PlayerBucketEmptyEvent e)->bucket(e));
        stages.handle(plugin.owner(),PlayerBucketFillEvent.class,EventStage.OBSERVE,(PlayerBucketFillEvent e)->bucket(e));
        stages.handle(plugin.owner(),BlockMultiPlaceEvent.class,EventStage.OBSERVE,(BlockMultiPlaceEvent e)->multiPlace(e));
    }
    private void moved(Block piston,java.util.List<Block> blocks,org.bukkit.block.BlockFace direction){
        terrain.changed(piston.getRelative(direction),null);
        for(Block b:blocks){terrain.changed(b,Material.AIR);terrain.changed(b.getRelative(direction),b.getType());}
    }
    /** Growth, decay, fluids and buckets change blocks too (1.30.0, stage OBSERVE, registered in {@link #handleChangeEvents}). */
    public void grow(BlockGrowEvent e){
        // A crop only getting older changes nothing for snow; a new block (cane, cactus, melon) does.
        if(e.getBlock().getType()!=e.getNewState().getType())terrain.changed(e.getBlock(),e.getNewState().getType());
    }
    public void spread(BlockSpreadEvent e){
        if(terrain.applying())return;
        Material to=e.getNewState().getType();
        // Grass and mycelium creeping over dirt leave the ground as it was for snow.
        if(e.getBlock().getType()==Material.DIRT&&(to==Material.GRASS_BLOCK||to==Material.MYCELIUM))return;
        terrain.changed(e.getBlock(),to);
    }
    public void structure(StructureGrowEvent e){for(org.bukkit.block.BlockState b:e.getBlocks())terrain.changed(b.getBlock(),b.getType());}
    public void fertilize(BlockFertilizeEvent e){for(org.bukkit.block.BlockState b:e.getBlocks())terrain.changed(b.getBlock(),b.getType());}
    public void decay(LeavesDecayEvent e){terrain.changed(e.getBlock(),Material.AIR);}
    public void sponge(SpongeAbsorbEvent e){for(org.bukkit.block.BlockState b:e.getBlocks())terrain.changed(b.getBlock(),b.getType());}
    public void fluid(FluidLevelChangeEvent e){terrain.changed(e.getBlock(),e.getNewData().getMaterial());}
    public void bucket(PlayerBucketEmptyEvent e){terrain.changed(e.getBlock(),null);}
    public void bucket(PlayerBucketFillEvent e){terrain.changed(e.getBlock(),Material.AIR);}
    public void multiPlace(BlockMultiPlaceEvent e){for(org.bukkit.block.BlockState b:e.getReplacedBlockStates())terrain.changed(b.getBlock(),null);}
    public Listener weatherListener() {
        return new Listener() {
            @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void weather(WeatherChangeEvent e){if(plugin.weather().owns(e.getWorld())&&!plugin.weather().applying())e.setCancelled(true);}
            @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void thunder(ThunderChangeEvent e){if(plugin.weather().owns(e.getWorld())&&!plugin.weather().applying())e.setCancelled(true);}
        };
    }
}
