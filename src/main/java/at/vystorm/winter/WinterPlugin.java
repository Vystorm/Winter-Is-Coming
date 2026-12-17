package at.vystorm.winter;

import at.vystorm.winter.menu.*;

import at.vystorm.winter.season.SeasonClock;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.season.HolidayRules;
import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.fun.SnowballDuels;
import Vystorm.vystorm_core.item.RewardPouch;
import at.vystorm.winter.storage.*;
import at.vystorm.winter.world.*;
import java.time.*;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class WinterPlugin implements WinterBootstrap.Mode {
    final WinterBootstrap owner;

    WinterPlugin(WinterBootstrap owner) { this.owner = owner; }
    public static WinterPlugin of(org.bukkit.plugin.Plugin plugin) {
        return plugin instanceof WinterBootstrap bootstrap && bootstrap.fullPlugin() instanceof WinterPlugin full ? full : null;
    }
    public org.bukkit.plugin.Plugin owner() { return owner; }
    public Server getServer() { return owner.getServer(); }
    public String getName() { return owner.getName(); }
    public boolean isEnabled() { return owner.isEnabled(); }
    public java.util.logging.Logger getLogger() { return owner.getLogger(); }
    public org.bukkit.configuration.file.FileConfiguration getConfig() { return owner.getConfig(); }
    public java.io.File getDataFolder() { return owner.getDataFolder(); }
    public void saveConfig() { owner.saveConfig(); }
    private void saveDefaultConfig() { owner.saveDefaultConfig(); }
    public void reloadConfig() {
        var candidate = new org.bukkit.configuration.file.YamlConfiguration();
        try {
            candidate.load(new java.io.File(getDataFolder(), "config.yml"));
            if (getConfig().getDefaults() != null) candidate.setDefaults(getConfig().getDefaults());
            WinterSettings.read(candidate);
            ColdModel.Settings.read(candidate);
            WarmthReserve.Settings.read(candidate);
            AdventCalendar.Settings.read(candidate);
            SnowballDuels.Settings.read(candidate);
            CommunityMissions.Settings.read(candidate);
            WinterSwitches next = WinterSwitches.read(candidate);
            BuildAreas.Settings.read(candidate, next.on(WinterSwitches.Feature.BUILD_HALO));
            Snowfall.Settings.read(candidate);
            at.vystorm.winter.world.DeepFreeze.Settings.read(candidate);
            getConfig().loadFromString(candidate.saveToString());
        } catch (org.bukkit.configuration.InvalidConfigurationException | java.io.IOException invalid) {
            throw new IllegalArgumentException("config.yml: " + invalid.getMessage(), invalid);
        }
    }

    WinterSettings settings;
    WinterSwitches switches;
    HubMode hubMode;
    org.bukkit.configuration.file.FileConfiguration runtimeConfig;

    public org.bukkit.configuration.file.FileConfiguration runtimeConfig() {
        return runtimeConfig == null ? getConfig() : runtimeConfig;
    }
    WinterState state;
    TrackedBlocks journal;
    /** The journal of 1.24.1 and older while its positions move into the chunks (1.24.2); null when there is none. */
    LegacyJournal legacyJournal;
    WinterTerrain terrain;
    WinterWeather weather;
    WinterFlags flags = WinterFlags.NONE;
    public WinterFlags flags() { return flags; }

    at.vystorm.winter.world.WinterStorms storms;
    WinterEvents events;
    WinterCold coldLoop;
    /** Frostbites (1.34.0, Minecraft 26.4); null in hub mode without spawns. */
    at.vystorm.winter.world.Frostbites frostbites;
    at.vystorm.winter.world.Aurora aurora;
    private at.vystorm.winter.world.WinterCrops crops;
    at.vystorm.winter.world.DeepFreeze.Settings deepFreeze = at.vystorm.winter.world.DeepFreeze.Settings.DEFAULTS;
    WarmthReserve.Settings reserve = WarmthReserve.Settings.DEFAULTS;
    ColdModel.Settings cold = ColdModel.Settings.DEFAULTS;
    AdventCalendar.Settings calendarSettings;
    CalendarStore calendarStore;
    at.vystorm.winter.world.WinterLamps lamps;
    WinterAdminMenu adminMenu;
    CalendarMenu calendar;
    WinterPlayerMenu playerMenu;
    WinterLists lists;
    /** Internal, not API. */
    public WinterLists lists() { return lists; }
    SnowballDuels.Settings snowballSettings = SnowballDuels.Settings.DEFAULTS;
    SnowballFight snowball;
    at.vystorm.winter.storage.SledRuns sledRuns;
    CommunityMissions missions;
    at.vystorm.winter.world.Snowfall snowfall;
    private WinterLocalSeasons localSeasonsHelper;
    WinterLocalSeasons localSeasons() {
        WinterLocalSeasons h = localSeasonsHelper;
        if (h == null) localSeasonsHelper = h = new WinterLocalSeasons(this);
        return h;
    }
    private WinterCoreLinks coreLinksHelper;
    WinterCoreLinks coreLinks() {
        WinterCoreLinks h = coreLinksHelper;
        if (h == null) coreLinksHelper = h = new WinterCoreLinks(this);
        return h;
    }
    private WinterTicks ticksHelper;
    WinterTicks ticks() {
        WinterTicks h = ticksHelper;
        if (h == null) ticksHelper = h = new WinterTicks(this);
        return h;
    }
    /** The command handlers; made on first use (stateless, so a second copy from a race does no harm). */
    private WinterCommands commands;
    WinterCommands commands() {
        WinterCommands c = commands;
        if (c == null) commands = c = new WinterCommands(this);
        return c;
    }
    /** The Core hub; set first thing in onEnable. */
    API core;
    TaskGroup tasks;
    /** Folia (1.36.0): the snow and ice engine and other world work from one timer stay off, see {@link #regionThreaded()}. */
    boolean regionThreaded;
    Lang lang;
    RewardPouch gifts;
    volatile SeasonCalendar.State season;
    volatile Set<UUID> activeWorlds = Set.of();
    volatile String holiday = "NONE";
    long revision;
    long generation;
    boolean failed;
    int seconds;
    ZonedDateTime previousClock;
    @Override public void onEnable() {
        try {
            if (!CoreApi.atLeast("0.88.0")) throw new IllegalStateException("Vystorm Core 0.88.0 or newer is required");
            core = CoreApi.api().orElseThrow();
            regionThreaded = core.tasks().regionThreaded();
            core.admin().updates().spigot(owner, 140367);
            saveDefaultConfig();
            // The file is registered without Core's full merge (a deleted mission goal must stay deleted), so the new
            // switches are written into an existing config.yml here, with their comments.
            if (WinterSwitches.addMissing(owner) > 0) reloadConfig();
            try {
                core.settings().config().registerAll(owner, () -> commandReload(getServer().getConsoleSender()), false);
            } catch (RuntimeException configMenuUnavailable) {
                getLogger().fine("Config menu unavailable: " + configMenuUnavailable);
            }
            hubMode = HubMode.read(getConfig());
            runtimeConfig = hubMode.apply(getConfig());
            settings = WinterSettings.read(runtimeConfig());
            for (String name : settings.worlds()) {
                World world = getServer().getWorld(name);
                if (world == null || world.getEnvironment() != World.Environment.NORMAL)
                    getLogger().warning("Configured winter world is not a loaded overworld: " + name);
            }
            cold = ColdModel.Settings.read(runtimeConfig());
            reserve = WarmthReserve.Settings.read(runtimeConfig());
            calendarSettings = AdventCalendar.Settings.read(runtimeConfig());
            snowballSettings = SnowballDuels.Settings.read(runtimeConfig());
            switches = WinterSwitches.read(runtimeConfig());
            deepFreeze = at.vystorm.winter.world.DeepFreeze.Settings.read(runtimeConfig());
            try {
                int fixed = LangMigration.migrateFolder(core.data().files(), getDataFolder().toPath().resolve("lang"));
                if (fixed > 0) getLogger().info("Updated placeholders in " + fixed + " language file(s); backups end in .bak-1.2");
            } catch (java.io.IOException failure) {
                getLogger().warning("Could not update language placeholders: " + failure);
            }
            lang = core.lang().register(owner);
            flags = WinterFlags.register(CoreApi.has(CoreApi.Capability.AREA_FLAGS), this, core);
            coreLinks().describeSwitches();
            try {
                if (on(WinterSwitches.Feature.TUTORIAL)) core.registerTutorial(owner);
            } catch (RuntimeException noTutorial) {
                getLogger().fine("Tutorial not registered: " + noTutorial);
            }
            gifts = core.loot().pouches().open(owner, core, "winter");
            state = new WinterState(getDataFolder().toPath().resolve("state.json"), core.data().files());
            legacyJournal = LegacyJournal.open(getDataFolder().toPath().resolve("blocks.jsonl"));
            ChunkRecordStorage chunkData = WinterTerrain.chunkStorage(owner);
            journal = new TrackedBlocks(chunkData, legacyJournal, WinterTicks.session(), message -> getLogger().warning(message));
            if (legacyJournal != null) getLogger().info("Moving " + legacyJournal.size() + " positions of the old journal blocks.jsonl into their chunks as the chunks load; the original file is kept as blocks.jsonl" + LegacyJournal.BACKUP_SUFFIX);
            if (hubMode.allows("season-spots") || hubMode.allows("build-mode"))
                zones = new at.vystorm.winter.world.SnowZones(getDataFolder().toPath().resolve("spots.yml"), core.data().files());
            if (hubMode.allows("build-mode") && regionThreaded)
                core.tasks().unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "Winter snow-free building areas");
            if (hubMode.allows("build-mode") && !regionThreaded) {
                building = new WinterBuilding(this, core, new at.vystorm.winter.world.BuildAreas(System::currentTimeMillis));
                zones.areas(building.areas());
            }
            blizzards = new at.vystorm.winter.world.BlizzardZones(getDataFolder().toPath().resolve("blizzards.yml"), core.data().files());
            if (zones != null) zones.extra((w, x, z) -> on(WinterSwitches.Feature.BLIZZARD_ZONES) && blizzards.coversColumn(w, x, z));
            locals = new at.vystorm.winter.season.LocalSeasons(id -> { World w = Bukkit.getWorld(id); return w == null ? id.toString() : w.getName(); });
            configureZones();
            syncBlizzardRegions();
            snowfall = new at.vystorm.winter.world.Snowfall(owner, new at.vystorm.winter.world.Snowfall.Host() {
                public boolean managed(World world) { return settings.includes(world); }
                public boolean winterActive(World world) {
                    return controls(world);
                }
                public boolean insideSpots(UUID world, double x, double z) {
                    // 1.32.0: and it is winter at this place (a spot or world with another season gets no flakes)
                    if (zones != null && !zones.insideSpots(world, x, z)) return false;
                    World w = Bukkit.getWorld(world);
                    return w == null || localColumn(w, x, z).winter();
                }
            }, core.settings().prefs());
            snowfall.configure(at.vystorm.winter.world.Snowfall.Settings.read(runtimeConfig()));
            getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event) {
                    snowfall.forget(event.getPlayer().getUniqueId());
                }
            }, owner);
            if (building != null) getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event) {
                    building.left(event.getPlayer());
                }
                /** Water a player pours keeps its halo, so no ice forms in it for a while (1.28.0). */
                @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
                public void bucket(org.bukkit.event.player.PlayerBucketEmptyEvent event) {
                    if (!failed) building.bucket(event.getPlayer(), event.getBlockClicked().getRelative(event.getBlockFace()));
                }
            }, owner);
            terrain = new WinterTerrain(this, journal, chunkData, core.area());
            if (hubMode.allows("weather")) weather = new WinterWeather(this, core.packages().clientBiomes());
            if (hubMode.allows("storms")) storms = new at.vystorm.winter.world.WinterStorms(this);
            blizzardEffects = new at.vystorm.winter.world.BlizzardEffects(this);
            seasonMenus = new SeasonMenus(this, core);
            refresh();
            if (hubMode.allows("world-events") || hubMode.allows("spawns")) events = new WinterEvents(this, core, hubMode.allows("world-events"));
            if (hubMode.allows("cold")) coldLoop = new WinterCold(this, core.compat().platform());
            if (hubMode.allows("spawns") && !regionThreaded) frostbites = new at.vystorm.winter.world.Frostbites(this);
            // Hub mode: the northern lights come with the weather, the winter crops with the frost
            if (hubMode.allows("weather")) aurora = new at.vystorm.winter.world.Aurora(this);
            if (hubMode.allows("frost")) crops = new at.vystorm.winter.world.WinterCrops(this);
            if (hubMode.allows("community-missions")) {
                missions = new CommunityMissions(this, new MissionStore(getDataFolder().toPath().resolve("community-missions.json"), core.data().files()), CommunityMissions.Settings.read(runtimeConfig()));
                getServer().getPluginManager().registerEvents(missions, owner);
            }
            calendarStore = new CalendarStore(getDataFolder().toPath().resolve("calendar.json"), core.data().files());
            if (hubMode.allows("lamps") && regionThreaded)
                core.tasks().unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "Winter lamps");
            if (hubMode.allows("lamps") && !regionThreaded) {
                lamps = new at.vystorm.winter.world.WinterLamps(this, new at.vystorm.winter.storage.LampStore(getDataFolder().toPath().resolve("lamps.json"), core.data().files()));
                getServer().getPluginManager().registerEvents(lamps, owner);
                lamps.handleBlockEvents(core.priority().stages());
            }
            lists = new WinterLists(this, core);
            adminMenu = new WinterAdminMenu(this, core);
            calendar = new CalendarMenu(this, core);
            playerMenu = new WinterPlayerMenu(this, core);
            try {
                WinterPanels.register(this, core, calendar, adminMenu, playerMenu);
            } catch (RuntimeException unavailable) {
                getLogger().info("Core panels unavailable; using chest menus: " + unavailable);
            }
            calendar.register();
            playerMenu.register();
            if (hubMode.allows("snowball-fight")) {
                snowball = new SnowballFight(this, new SnowballScores(getDataFolder().toPath().resolve("snowball.json"), core.data().files()), core);
                snowball.registerPlayerMenu();
                getServer().getPluginManager().registerEvents(snowball, owner);
                snowball.handleDamageEvents(core.priority().stages());
            }
            at.vystorm.winter.world.WinterListeners blockAndWorldListeners = new WinterListeners(this, terrain);
            getServer().getPluginManager().registerEvents(blockAndWorldListeners, owner);
            if (weather != null) getServer().getPluginManager().registerEvents(blockAndWorldListeners.weatherListener(), owner);
            if (coldLoop != null || missions != null)
                getServer().getPluginManager().registerEvents(blockAndWorldListeners.mealListener(), owner);
            if (coldLoop != null) getServer().getPluginManager().registerEvents(blockAndWorldListeners.coldQuitListener(), owner);
            // Folia: the snow and ice engine is off, so its block and world events are not followed either
            if (!regionThreaded) {
                blockAndWorldListeners.handleBlockEvents(core.priority().stages());
                blockAndWorldListeners.handleTerrainEvents(core.priority().stages());
                blockAndWorldListeners.handleChangeEvents(core.priority().stages());
            } else core.tasks().unsupported(owner, TaskGroup.ServerFeature.MAIN_THREAD, "Winter snow, ice and frost on the ground");
            if (crops != null) core.priority().stages().handle(owner, org.bukkit.event.block.BlockGrowEvent.class,
                    Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.ADJUST, (org.bukkit.event.block.BlockGrowEvent e) -> { if (!failed) crops.grow(e); });
            Throwable noEditEvents = regionThreaded ? null : WinterCoreLinks.editAware(CoreApi.has("blocks-edited-event"), () -> at.vystorm.winter.world.EditAware.register(owner, core, terrain));
            if (noEditEvents != null) getLogger().warning("Bulk edits of other plugins are not followed: " + noEditEvents);
            getServer().getPluginManager().registerEvents(calendar, owner);
            if (hubMode.allows("sledding")) {
                sledRuns = new at.vystorm.winter.storage.SledRuns(getDataFolder().toPath().resolve("sledruns.json"), core.data().files());
                getServer().getPluginManager().registerEvents(new at.vystorm.winter.world.Sledding(owner, new at.vystorm.winter.world.Sledding.Host() {
                    public WinterFlags flags() { return WinterPlugin.this.flags; }
                    public at.vystorm.winter.world.Sledding.Options sleddingOptions() {
                        return WinterPlugin.this.sleddingOptions();
                    }
                    public at.vystorm.winter.storage.SledRuns sledRuns() {
                        return sledRuns;
                    }
                    public void sledMessage(Player player, String key, Object... placeholders) {
                        lang.send(player, key, placeholders);
                    }
                }), owner);
            }
            try {
                WinterPlaceholders.register(core.placeholders(), owner, lang, coreLinks().placeholderSource());
            } catch (RuntimeException unavailable) {
                getLogger().warning("Placeholders not registered: " + unavailable);
            }
            rankingsReady = hubMode.allows("rankings");
            if (rankingsReady) applyRankings();
            core.command().register(owner, lang, WinterCommandTree.commandSpec(this));
            if (!regionThreaded) for (World world : getServer().getWorlds()) for (Chunk chunk : world.getLoadedChunks()) terrain.load(chunk);
            tasks = core.tasks().of(owner, "WinterIsComing");
            startTasks();
            getLogger().info("WinterIsComing ready: " + season.phase() + ", tracked positions in loaded chunks=" + journal.size()
                    + (legacyJournal == null ? "" : ", waiting in the old journal=" + journal.legacyPending()));
        } catch (Exception | LinkageError failure) {
            getLogger().log(Level.SEVERE, "WinterIsComing could not start safely", failure);
            getServer().getPluginManager().disablePlugin(owner);
        }
    }
    void startTasks() { ticks().startTasks(); }
    public WinterSettings settings() {
        return settings;
    }
    /** Core task group of the plugin (null before start and in tests that mock the plugin). */
    public TaskGroup tasks() { return tasks; }
    /**
     * True on Folia (1.36.0): snow, ice and frost on the ground, winter lamps, snow-free building areas and frostbites stay
     * off there (they change blocks all over the world from one timer); weather, storms, cold, snowfall, northern
     * lights, menus and the other player features run on each player's own thread.
     */
    public boolean regionThreaded() { return regionThreaded; }
    /** Settings of the Minecraft 26.4 features (1.34.0). */
    public at.vystorm.winter.world.DeepFreeze.Settings deepFreeze() {
        return deepFreeze;
    }
    /** Frostbites; null in hub mode without spawns. */
    public at.vystorm.winter.world.WinterCrops crops() { return crops; }
    public at.vystorm.winter.world.Frostbites frostbites() {
        return frostbites;
    }
    /** The 1.24.0 feature switches as read with the last (re)load; everything on before the first read. */
    public WinterSwitches switches() {
        return switches == null ? WinterSwitches.DEFAULTS : switches;
    }
    /** Events (storms, missions, New Year) also as chat lines; off by default, they show in the world and the action bar. */
    public boolean eventChat() { return on(WinterSwitches.Feature.EVENT_CHAT); }

    /** Internal, not API. */
    public boolean on(WinterSwitches.Feature feature) {
        return switches().on(feature);
    }
    /** Answers a command of a switched-off feature with the one shared message; true when the feature is off. */
    public boolean off(CommandSender sender, boolean on) {
        if (on) return false;
        lang.send(sender, WinterSwitches.OFF_MESSAGE);
        return true;
    }
    /**
     * Answers a command or button whose own switch is on but which needs the switch at {@code path}, when that one is
     * off: the message names it. True when it is off.
     */
    public boolean needs(CommandSender sender, boolean on, String path) {
        if (on) return false;
        lang.send(sender, WinterSwitches.NEEDS_MESSAGE, "name", lang.plain(sender, WinterSwitches.labelKey(path)), "switch", path);
        return true;
    }
    /** Same as {@link #needs(CommandSender, boolean, String)} for a switch read with the last load. */
    public boolean needs(CommandSender sender, String path) {
        return needs(sender, switches().onPath(path), path);
    }
    /** For panels: null while the switch at {@code path} is on, else the plain "needs" text naming it. */
    public String needsText(CommandSender sender, String path) {
        if (switches().onPath(path)) return null;
        return lang.plain(sender, WinterSwitches.NEEDS_MESSAGE, "name", lang.plain(sender, WinterSwitches.labelKey(path)), "switch", path);
    }
    /**
     * Duels: "off" when {@code snowball-fight.duels.enabled} is off, the needs message naming snowball fights when only
     * {@code snowball-fight.enabled} is off. True when the duel is refused.
     */
    boolean duelsRefused(CommandSender sender) {
        return off(sender, on(WinterSwitches.Feature.DUELS))
                || needs(sender, snowballSettings == null || snowballSettings.enabled(), "snowball-fight.enabled");
    }
    at.vystorm.winter.world.SnowZones zones;
    /** Season spots and build mode: where the plugin may lay snow (1.20.0). */
    public at.vystorm.winter.world.SnowZones zones() {
        return zones;
    }
    void configureZones() {
        if (zones != null) zones.configure(on(WinterSwitches.Feature.SPOTS) && runtimeConfig().getBoolean("season-spots.only-inside", true));
        configureLocals();
        if (building != null) {
            var areas = building.areas();
            areas.configure(at.vystorm.winter.world.BuildAreas.Settings.read(runtimeConfig(), switches().on(WinterSwitches.Feature.BUILD_HALO)));
            if (!building.enabled()) {
                areas.clear();
                if (terrain != null) terrain.sweep().clear();
            }
        }
    }
    WinterBuilding building;
    /** Snow-free building (1.28.0); null before the start. Internal, not API. */
    public WinterBuilding building() {
        return building;
    }
    /** The snow-free building circles the terrain pass asks; null before the start. */
    public at.vystorm.winter.world.BuildAreas buildAreas() {
        return building == null ? null : building.areas();
    }
    /** A player placed or broke a block (Core stages, not cancelled): the snow-free building rules without a click. */
    public void builtNear(Player player, org.bukkit.block.Block block, boolean placed) {
        if (building == null || failed) return;
        if (placed) building.placed(player, block);
        else building.broke(player, block);
    }
    void tickBuilding() {
        if (building != null && !failed) building.tick();
    }
    void commandBuild(Player player) { commands().commandBuild(player); }
    public at.vystorm.winter.world.Snowfall snowfall() {
        return snowfall;
    }
    /** Value for the admin slider: 0 when the falling snow is off. */
    public int snowfallSlider() {
        var s = snowfall == null ? null : snowfall.settings();
        return s == null || !s.enabled() ? 0 : s.amount();
    }
    /** Internal, not API. */
    public void commandSnowfall(Player player) { commands().commandSnowfall(player); }
    /** Internal, not API. */
    public void commandSpot(org.bukkit.command.CommandSender sender, String action, String name, Integer radius) { commands().commandSpot(sender, action, name, radius); }

    static String worldName(UUID id) { World w = Bukkit.getWorld(id); return w == null ? id.toString() : w.getName(); }

    /** Internal, not API. */
    public static String spotLocation(SnowZones.Spot spot) {
        World world = Bukkit.getWorld(spot.world());
        return (world == null ? spot.world().toString() : world.getName()) + " " + spot.x() + ", " + spot.z() + ", r" + spot.radius();
    }


    public WinterState state() {
        return state;
    }
    public WinterTerrain terrain() {
        return terrain;
    }
    public WinterWeather weather() {
        return weather;
    }
    public at.vystorm.winter.world.WinterStorms storms() {
        return storms;
    }
    public WinterCold coldLoop() {
        return coldLoop;
    }
    public ColdModel.Settings cold() {
        return cold;
    }
    public WarmthReserve.Settings reserve() {
        return reserve;
    }
    public AdventCalendar.Settings calendarSettings() {
        return calendarSettings;
    }
    public CalendarStore calendarStore() {
        return calendarStore;
    }
    public at.vystorm.winter.world.WinterLamps lamps() {
        return lamps;
    }
    // The clock is read per block by the season terrain loop; rebuild it only when its three settings change (1.19.1).
    private SeasonClock clockCache;
    private String clockKey;
    public SeasonClock clock() {
        boolean enabled = runtimeConfig().getBoolean("seasons.enabled", false);
        String mode = runtimeConfig().getString("seasons.mode", "real"), start = runtimeConfig().getString("seasons.start", "2026-01-05");
        String key = enabled + "|" + mode + "|" + start;
        if (clockCache == null || !key.equals(clockKey)) {
            clockCache = new SeasonClock(enabled, SeasonClock.Mode.parse(mode), SeasonClock.anchor(start));
            clockKey = key;
        }
        return clockCache;
    }
    public SeasonClock.Now seasonNow() {
        return clock().at(date(), season.intensity() > 0);
    }
    /** Admin menu: jumps to the first day of the following season. Internal, not API. */
    public void nextSeason(Player player) {
        LocalDate today = date();
        LocalDate next = clock().next(today, season.intensity() > 0, settings.calendar().nextStart(today));
        if (!commands().setDate(player, next.toString())) return;
        lang.send(player, "season-now", "season", lang.text(player, "season-name-" + seasonNow().season().name().toLowerCase(java.util.Locale.ROOT)));
    }
    /** Internal, not API. */
    public String phaseName() {
        return season.phase();
    }
    /** Internal, not API. */
    public String modeName() {
        return failed ? "FAULTED" : state.data().thaw ? "THAW" : state.data().manualDate == null ? "CALENDAR" : "MANUAL";
    }
    /** Internal, not API. */
    public long strengthPercent() {
        return Math.round(season.intensity() * 100);
    }
    /** Internal, not API. */
    public boolean hasOverride() { return state != null && (state.data().manualDate != null || state.data().thaw); }
    boolean manualDate() {
        return state != null && state.data().manualDate != null;
    }
    public SnowballDuels.Settings snowballSettings() {
        return snowballSettings;
    }
    CalendarMenu calendarMenu() {
        return calendar;
    }
    /** Internal, not API. */
    public SnowballFight snowballFight() {
        return snowball;
    }
    /** Internal, not API. */
    public void commandRoot(CommandSender sender) { commands().commandRoot(sender); }
    public boolean faulted() {
        return failed;
    }
    public Lang lang() {
        return lang;
    }
    public RewardPouch gifts() {
        return gifts;
    }
    public CommunityMissions missions() {
        return missions;
    }
    public SeasonCalendar.State season() {
        return season;
    }
    public String holiday() {
        return holiday;
    }
    public Set<UUID> activeWorldIds() {
        return activeWorlds;
    }
    public long revision() {
        return revision;
    }
    public long generation() {
        return generation;
    }
    public boolean controls(World world) {
        if (failed || !settings.includes(world) || state.data().thaw) return false;
        // 1.32.0: winter anywhere in the world (its own season, a spot with own settings, a blizzard zone)
        return locals == null ? season.intensity() > 0 : locals.winterSomewhere(world.getUID());
    }
    /** True while the plugin lets it snow where this player is (the cold counts it as snowfall). */
    public boolean snowingAt(Player player) {
        return weather != null ? weather.snowingFor(player) : player.getWorld().hasStorm();
    }
    /** The visible winter at a player (weather, snow colours, storms, cold): {@link #controls} and inside the spots, if they limit the world. */
    public boolean winterAt(Player player) {
        Location where = player.getLocation();
        return SnowZones.winterAt(controls(player.getWorld()), zones, player.getWorld().getUID(), where.getX(), where.getZ())
                && localAt(where).winter();
    }

    // ---- season per world and spot, permanent blizzard zones (1.32.0) -----------------------------------------------

    at.vystorm.winter.season.LocalSeasons locals;
    at.vystorm.winter.world.BlizzardZones blizzards;
    at.vystorm.winter.world.BlizzardEffects blizzardEffects;
    SeasonMenus seasonMenus;
    int blizzardTicks;

    /** The seasons of all places; null before the start. */
    public at.vystorm.winter.season.LocalSeasons locals() { return locals; }
    /** Permanent blizzard zones while their switch is on, else null. */
    public at.vystorm.winter.world.BlizzardZones blizzards() { return on(WinterSwitches.Feature.BLIZZARD_ZONES) ? blizzards : null; }
    /** The zones also while their switch is off (menus and commands answer the off message themselves). Internal, not API. */
    public at.vystorm.winter.world.BlizzardZones blizzardStore() { return blizzards; }
    /** Internal, not API. */
    public SeasonMenus seasonMenus() { return seasonMenus; }

    /** Internal, not API. */
    public void configureLocals() { localSeasons().configureLocals(); }

    public long localsRevision() { return localSeasons().localsRevision(); }


    public at.vystorm.winter.season.SeasonRules.Local localColumn(World world, double x, double z) { return localSeasons().localColumn(world, x, z); }

    public at.vystorm.winter.season.SeasonRules.Local localAt(Location where) { return localSeasons().localAt(where); }

    public boolean noWinterAt(Player player) { return localSeasons().noWinterAt(player); }

    public Optional<at.vystorm.winter.world.BlizzardZones.Zone> blizzardAt(Player player) { return localSeasons().blizzardAt(player); }

    public boolean winterSomewhere(World world) { return localSeasons().winterSomewhere(world); }
    public boolean workSomewhere(World world) { return localSeasons().workSomewhere(world); }
    public boolean plantsSomewhere(World world) { return localSeasons().plantsSomewhere(world); }
    public double worldIntensity(World world) { return localSeasons().worldIntensity(world); }
    public String worldPhase(World world) { return localSeasons().worldPhase(world); }
    public boolean islandsOnly(World world) { return localSeasons().islandsOnly(world); }


    /** Internal, not API. */
    public void syncBlizzardRegions() { localSeasons().syncBlizzardRegions(); }
    public LocalDate date() {
        return state.data().manualDate == null ? LocalDate.now(settings.zone()) : LocalDate.parse(state.data().manualDate);
    }
    public void refresh() { ticks().refresh(); }
    String holidayFor(LocalDate date, SeasonCalendar.State s) { return ticks().holidayFor(date, s); }
    /** The tracking limit stopped new snow and ice (1.24.2): told once in the console, shown in /winter status. */
    public void trackingLimitReached(long limit) {
        getLogger().warning("Winter stopped placing snow: tracking limit " + limit + " reached; raise performance.max-tracked-blocks");
    }
    public void storageFailure(Exception failure) {
        if (failed) return;
        failed = true;
        getLogger().log(Level.SEVERE, "Winter storage failed; world edits, events and rewards stopped", failure);
        if (weather != null) weather.close();
        if (storms != null) storms.close();
        if (events != null) events.close();
        if (tasks != null) tasks.cancel();
        if (coldLoop != null) coldLoop.close();
    }
    // ---- command --------------------------------------------------------------------------------------------------

    /** Internal, not API. */
    public boolean duelsOn() { return coreLinks().duelsOn(); }

    // ---- rankings winter:snowball-hits and winter:snowball-wins (1.26.0, Core 0.67.0) ----

    /** Set once the placeholders are registered at start; a refusal is logged once per run. */
    boolean rankingsReady, rankingsRefused;

    boolean hitsRanked() { return coreLinks().hitsRanked(); }

    boolean winsRanked() { return coreLinks().winsRanked(); }

    void applyRankings() { coreLinks().applyRankings(); }

    /** Internal, not API. */
    public void commandAdmin(Player player) { commands().commandAdmin(player); }
    void commandSeason(CommandSender sender, String kind, String name, String key, String value) { commands().commandSeason(sender, kind, name, key, value); }
    void commandBlizzard(CommandSender sender, String action, String name, String a, String b) { commands().commandBlizzard(sender, action, name, a, b); }
    List<String> dateOptions(String prefix) { return commands().dateOptions(prefix); }
    void commandStatus(CommandSender sender) { commands().commandStatus(sender); }
    /** 20.0 -> "20", 22.5 -> "22.5". */
    static String plainNumber(double value) {
        return value == Math.rint(value) ? Long.toString((long)value) : Double.toString(value);
    }
    /** Internal, not API. */
    public void commandMissions(Player player) { commands().commandMissions(player); }

    /** Internal, not API. */
    public void commandWarmth(Player player) { commands().commandWarmth(player); }
    /** Internal, not API. */
    public void commandCalendar(Player player) { commands().commandCalendar(player); }
    /** Internal, not API. */
    public void commandSnowball(Player player) { commands().commandSnowball(player); }

    /** Internal, not API. */
    public void commandStorm(CommandSender sender, String action, String world) { commands().commandStorm(sender, action, world); }
    /** Internal, not API. */
    public void commandStorm(CommandSender sender, String action) { commands().commandStorm(sender, action); }

    /** Internal, not API. */
    public record Outlook(String key, Object... args) {}
    /** Internal, not API. */
    public Outlook stormOutlook(CommandSender sender, World world) { return commands().stormOutlook(sender, world); }

    // ---- sledding ----------------------------------------------------------------------------------------------------

    at.vystorm.winter.world.Sledding.Options sleddingOptions() {
        return new at.vystorm.winter.world.Sledding.Options(runtimeConfig().getBoolean("sledding.enabled", true),
                Math.clamp(runtimeConfig().getDouble("sledding.speed-multiplier", 1.6), 1.0, 4.0), Math.clamp(runtimeConfig().getDouble("sledding.max-speed", 0.7), 0.1, 2.0),
                on(WinterSwitches.Feature.SLED_RUNS));
    }
    /** Internal, not API. */
    public void commandSled(CommandSender sender, String action, String rawName) { commands().commandSled(sender, action, rawName); }

    /** Internal, not API. */
    public SledRuns runs() { return sledRuns; }
    /** Internal, not API. */
    public void commandSurrender(Player player) { commands().commandSurrender(player); }
    /** Internal, not API. */
    public void commandDuel(Player player, String name) { commands().commandDuel(player, name); }
    void commandClaims(CommandSender sender) { commands().commandClaims(sender); }
    /** The old admin gate: permission (also checked by the command tree) and no storage fault. */
    boolean admin(CommandSender sender) { return commands().admin(sender); }
    void commandPreview(CommandSender sender, String input) { commands().commandPreview(sender, input); }
    /** Internal, not API. */
    public void commandSetDate(CommandSender sender, String input) { commands().commandSetDate(sender, input); }
    /** Internal, not API. */
    public void commandResume(CommandSender sender) { commands().commandResume(sender); }
    /** Internal, not API. */
    public void confirmAdmin(CommandSender sender, String description, Runnable apply) { commands().confirmAdmin(sender, description, apply); }
    /** Internal, not API. */
    public String thawWorlds() { return String.join(", ", new TreeSet<>(settings.worlds())); }
    /** Internal, not API. */
    public void commandThaw(CommandSender sender) { commands().commandThaw(sender); }
    /** Internal, not API. */
    public void applyThaw(CommandSender sender) { commands().applyThaw(sender); }
    /** Internal, not API. */
    public void commandReload(CommandSender sender) { commands().commandReload(sender); }
    /** Strict ISO date (YYYY-MM-DD); null when the text is not a real calendar date. */
    public static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeException failure) {
            return null;
        }
    }
    /** Today plus the start, peak, thaw and end of the current or next season, filtered by prefix. */
    static List<String> dateSuggestions(SeasonCalendar calendar, LocalDate today, String prefix) {
        List<LocalDate> dates = new ArrayList<>();
        dates.add(today);
        dates.addAll(calendar.boundaries(today));
        return dates.stream().distinct().sorted().map(LocalDate::toString).filter(s -> s.startsWith(prefix)).toList();
    }
    LocalDate nextWinter(LocalDate day) {
        var clock = clock();
        if (!clock.enabled() || clock.mode() == SeasonClock.Mode.REAL) return settings.calendar().nextStart(day);
        do { day = clock.next(day, false, day); } while (clock.at(day, false).season() != SeasonClock.Season.WINTER);
        return day;
    }

    Optional<SeasonCalendar.Milestone> milestone(LocalDate day) {
        var clock = clock();
        var calendar = settings.calendar();
        if (!clock.enabled() || clock.mode() == SeasonClock.Mode.REAL) return calendar.nextMilestone(day);
        var now = clock.at(day, false);
        if (now.season() != SeasonClock.Season.WINTER) return Optional.empty();
        var end = clock.next(day, false, day);
        var simulated = calendar.winterDate(now.progress());
        var target = calendar.nextMilestone(simulated);
        if (target.isEmpty()) return Optional.of(new SeasonCalendar.Milestone("end", end));
        LocalDate date = day.plusDays(1);
        while (date.isBefore(end) && calendar.winterDate(clock.at(date, false).progress()).isBefore(target.get().date())) date = date.plusDays(1);
        return Optional.of(new SeasonCalendar.Milestone(target.get().name(), date));
    }
    /** Internal, not API. */
    public String claim(CommandSender sender) { return commands().claim(sender); }

    public void harvestHint(Player player) {
        var prefs = core.settings().prefs();
        if (prefs.bool(owner, player, "harvest-hint-shown", false)) return;
        prefs.setBool(owner, player, "harvest-hint-shown", true);
        lang.actionBar(player, "seasonal-harvest");
    }
    public void holidayVisit(Player player) {
        if (failed || !settings.includes(player.getWorld()) || !player.hasPermission("winter.claim")) return;
        try {
            if (creditHoliday(player, true)) lang.send(player, "holiday-credit");
        } catch (RuntimeException failure) { storageFailure(failure); }
    }

    boolean creditHoliday(Player player, boolean visit) {
        LocalDate real = LocalDate.now(settings.zone());
        var realSeason = settings.calendar().at(real);
        String holiday = holidayFor(real, realSeason);
        if (holiday.equals("NONE") || (visit && holiday.equals("NEW_YEAR"))) return false;
        String key = HolidayRules.giftId(real, holiday, realSeason.adventWeek(), settings.christmasStart(), settings.christmasEnd());
        return gifts.credit(player.getUniqueId(), key, new ItemStack(settings.reward(), settings.rewardAmount()));
    }

    @Override public void onDisable() {
        if (tasks != null) tasks.close();
        if (weather != null) weather.close();
        if (events != null) events.close();
        if (coldLoop != null) coldLoop.close();
        if (frostbites != null) frostbites.close();
        if (snowball != null) snowball.close();
        if (terrain != null) terrain.close();
        if (legacyJournal != null) try {
            legacyJournal.close();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Could not save the old winter journal (its previous copy stays valid)", e);
        }
    }
}
