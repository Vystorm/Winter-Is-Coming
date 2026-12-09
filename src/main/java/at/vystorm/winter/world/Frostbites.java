package at.vystorm.winter.world;

import at.vystorm.winter.WinterPlugin;
import at.vystorm.winter.WinterSwitches;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Frostbites (1.34.0, Minecraft 26.4): a zombie that stays outside under the open sky in deep winter or in a blizzard
 * zone turns into the vanilla frostbite, as a zombie in powder snow does in vanilla. Leather armour keeps it a zombie,
 * as in vanilla. The new mob is vanilla's own (no custom mob): spawned by its type, given the zombie's equipment, name,
 * age and target, announced to other plugins with an {@link EntityTransformEvent} ({@code FROZEN}) and with vanilla's
 * conversion sound. Nothing is written to chat.
 */
public final class Frostbites {
    /** Ticks between two checks. */
    public static final int PERIOD_TICKS = 20;
    /** Only zombies within this many blocks of a player are looked at (where mobs are active anyway). */
    static final double PLAYER_RANGE = 96;

    private final WinterPlugin plugin;
    /** Seconds each zombie has spent outside in the cold; zombies that leave the cold start again. */
    private final Map<UUID, Integer> exposed = new HashMap<>();
    private long converted;

    public Frostbites(WinterPlugin plugin) { this.plugin = plugin; }

    /** Zombies turned since the start (for the status line and the proof). */
    public long converted() { return converted; }

    /** Whether this server has frostbites at all (Minecraft 26.4 and newer). */
    public static boolean available() { return DeepFreeze.frostbite() != null; }

    /** Runs every {@link #PERIOD_TICKS} ticks. */
    public void tick() {
        EntityType frostbite = DeepFreeze.frostbite();
        if (frostbite == null || !plugin.switches().on(WinterSwitches.Feature.FROSTBITES)) {
            exposed.clear();
            return;
        }
        DeepFreeze.Settings s = plugin.deepFreeze();
        int seconds = Math.max(1, s.frostbiteSeconds());
        Set<UUID> seen = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            if (world.getPlayers().isEmpty() || !plugin.controls(world)) continue;
            for (Zombie zombie : world.getEntitiesByClass(Zombie.class)) {
                if (zombie.getType() != EntityType.ZOMBIE || !zombie.isValid() || zombie.isDead()) continue;
                if (!nearPlayer(zombie)) continue;
                UUID id = zombie.getUniqueId();
                if (!turns(id, s.frostbiteChance()) || !cold(zombie, s)) continue;
                seen.add(id);
                int now = exposed.merge(id, PERIOD_TICKS / 20, Integer::sum);
                if (now < seconds) continue;
                exposed.remove(id);
                if (crowded(zombie, frostbite, s.frostbiteMaxNearby())) continue;
                if (convert(zombie, frostbite)) converted++;
            }
        }
        exposed.keySet().retainAll(seen);
    }

    /** Stable per zombie: the same zombie turns or does not, whatever the restart or the moment. */
    static boolean turns(UUID id, double chance) {
        if (chance <= 0) return false;
        if (chance >= 1) return true;
        long bits = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 29) ^ 0x5DEECE66DL;
        bits ^= bits >>> 33;
        bits *= 0xff51afd7ed558ccdL;
        bits ^= bits >>> 33;
        return (bits >>> 11) / (double)(1L << 53) < chance;
    }

    /**
     * Deep winter at the position (its own season: world, spot or blizzard zone, not in the thaw) or inside a blizzard
     * zone, under the open sky, not in water, outside protected regions and excluded biomes, and no leather on it.
     */
    private boolean cold(Zombie zombie, DeepFreeze.Settings s) {
        if (zombie.isInWater() || zombie.isConverting()) return false;
        Location at = zombie.getLocation();
        World world = at.getWorld();
        if (world == null || !plugin.settings().includes(world)) return false;
        if (zombie.getEyeLocation().getBlock().getLightFromSky() < 15) return false;
        if (plugin.settings().excludedBiomes().contains(BiomeKeys.key(at.getBlock().getBiome()))) return false;
        if (plugin.terrain() == null || !plugin.terrain().allowed(at)) return false;
        if (!deepWinter(at, s.frostbiteMinIntensity())) return false;
        return !leather(zombie.getEquipment());
    }

    private boolean deepWinter(Location at, double minStrength) {
        var zones = plugin.blizzards();
        if (zones != null && zones.at(at.getWorld().getUID(), at.getX(), at.getY(), at.getZ()).isPresent()) return true;
        var here = plugin.localAt(at);
        return deepWinter(here.phase(), here.intensity(), minStrength);
    }

    /** Pure: deep winter is a winter of at least {@code minStrength} that is not in its thaw. */
    static boolean deepWinter(String phase, double intensity, double minStrength) {
        return intensity > 0 && intensity >= minStrength && !"THAW".equals(phase) && !"OFF".equals(phase);
    }

    private static boolean leather(EntityEquipment equipment) {
        if (equipment == null) return false;
        for (ItemStack item : equipment.getArmorContents()) {
            if (item == null) continue;
            Material m = item.getType();
            if (m == Material.LEATHER_HELMET || m == Material.LEATHER_CHESTPLATE || m == Material.LEATHER_LEGGINGS || m == Material.LEATHER_BOOTS) return true;
        }
        return false;
    }

    private static boolean nearPlayer(Entity entity) {
        Location at = entity.getLocation();
        double max = PLAYER_RANGE * PLAYER_RANGE;
        for (var player : entity.getWorld().getPlayers()) if (player.getLocation().distanceSquared(at) <= max) return true;
        return false;
    }

    private static boolean crowded(Zombie zombie, EntityType frostbite, int max) {
        if (max <= 0) return true;
        double r = DeepFreeze.Settings.NEARBY;
        return zombie.getWorld().getNearbyEntities(zombie.getLocation(), r, r, r, e -> e.getType() == frostbite).size() >= max;
    }

    /** Replaces the zombie with a frostbite; false when another plugin cancelled the transform or nothing spawned. */
    @SuppressWarnings("unchecked")
    boolean convert(Zombie zombie, EntityType type) {
        Class<? extends Entity> kind = type.getEntityClass();
        if (kind == null || !zombie.isValid()) return false;
        Location at = zombie.getLocation();
        Entity spawned;
        try {
            spawned = at.getWorld().spawn(at, (Class<Entity>)kind, created -> copy(zombie, created));
        } catch (RuntimeException failed) {
            plugin.getLogger().fine("Frostbite could not spawn: " + failed);
            return false;
        }
        if (spawned == null) return false;
        EntityTransformEvent event = new EntityTransformEvent(zombie, List.of(spawned), EntityTransformEvent.TransformReason.FROZEN);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled() || !spawned.isValid()) {
            spawned.remove();
            return false;
        }
        zombie.remove();
        // Vanilla's own sound of this conversion (26.4); the key is looked up by name, a missing one is silent.
        at.getWorld().playSound(at, "minecraft:entity.zombie.converted_to_frostbite", SoundCategory.HOSTILE, 1.0f, 1.0f);
        return true;
    }

    /** What vanilla's conversion keeps: position and look, name, baby, equipment with drop chances, target, persistence. */
    private static void copy(Zombie from, Entity to) {
        to.setRotation(from.getLocation().getYaw(), from.getLocation().getPitch());
        // The String name works on Spigot and Paper alike (a Component name would not link on Spigot).
        @SuppressWarnings("deprecation") String name = from.getCustomName();
        if (name != null) {
            setName(to, name);
            to.setCustomNameVisible(from.isCustomNameVisible());
        }
        to.setSilent(from.isSilent());
        to.setGlowing(from.isGlowing());
        to.setInvulnerable(from.isInvulnerable());
        if (to instanceof Zombie zombie) zombie.setBaby(from.isBaby());
        if (to instanceof LivingEntity living) {
            living.setRemoveWhenFarAway(from.getRemoveWhenFarAway());
            living.setAI(from.hasAI());
            EntityEquipment source = from.getEquipment(), target = living.getEquipment();
            if (source != null && target != null) {
                for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                        EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
                    ItemStack item = source.getItem(slot);
                    // A frostbite may spawn with an ice ball in its hand: keep it when the zombie's hand was empty.
                    if (item == null || item.getType().isAir()) continue;
                    target.setItem(slot, item.clone());
                    dropChance(target, slot, dropChance(source, slot));
                }
            }
        }
        if (to instanceof Mob mob && from.getTarget() != null) mob.setTarget(from.getTarget());
        if (from.isPersistent()) to.setPersistent(true);
    }

    /** Per slot, with the getters Spigot has too (the EquipmentSlot variant is Paper only). */
    private static float dropChance(EntityEquipment e, EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> e.getHelmetDropChance();
            case CHEST -> e.getChestplateDropChance();
            case LEGS -> e.getLeggingsDropChance();
            case FEET -> e.getBootsDropChance();
            case OFF_HAND -> e.getItemInOffHandDropChance();
            default -> e.getItemInMainHandDropChance();
        };
    }
    private static void dropChance(EntityEquipment e, EquipmentSlot slot, float chance) {
        switch (slot) {
            case HEAD -> e.setHelmetDropChance(chance);
            case CHEST -> e.setChestplateDropChance(chance);
            case LEGS -> e.setLeggingsDropChance(chance);
            case FEET -> e.setBootsDropChance(chance);
            case OFF_HAND -> e.setItemInOffHandDropChance(chance);
            default -> e.setItemInMainHandDropChance(chance);
        }
    }

    @SuppressWarnings("deprecation")
    private static void setName(Entity to, String name) { to.setCustomName(name); }

    /** Forgets everything (reload, stop). */
    public void close() { exposed.clear(); }
}
