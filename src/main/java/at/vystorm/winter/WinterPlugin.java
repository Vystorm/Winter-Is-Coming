package at.vystorm.winter;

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
    private final WinterBootstrap owner;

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

    private WinterSettings settings;
    private WinterSwitches switches;
    private HubMode hubMode;
    private org.bukkit.configuration.file.FileConfiguration runtimeConfig;

    public org.bukkit.configuration.file.FileConfiguration runtimeConfig() {
        return runtimeConfig == null ? getConfig() : runtimeConfig;
    }
    private WinterState state;
    private TrackedBlocks journal;
    /** The journal of 1.24.1 and older while its positions move into the chunks (1.24.2); null when there is none. */
    private LegacyJournal legacyJournal;
    private WinterTerrain terrain;
    private WinterWeather weather;
    private WinterFlags flags = WinterFlags.NONE;
    public WinterFlags flags() { return flags; }

    private at.vystorm.winter.world.WinterStorms storms;
    private WinterEvents events;
    private WinterCold coldLoop;
    /** Frostbites (1.34.0, Minecraft 26.4); null in hub mode without spawns. */
    private at.vystorm.winter.world.Frostbites frostbites;
    private at.vystorm.winter.world.Aurora aurora;
    private at.vystorm.winter.world.WinterCrops crops;
    private at.vystorm.winter.world.DeepFreeze.Settings deepFreeze = at.vystorm.winter.world.DeepFreeze.Settings.DEFAULTS;
    private WarmthReserve.Settings reserve = WarmthReserve.Settings.DEFAULTS;
    private ColdModel.Settings cold = ColdModel.Settings.DEFAULTS;
    private AdventCalendar.Settings calendarSettings;
    private CalendarStore calendarStore;
    private at.vystorm.winter.world.WinterLamps lamps;
    private WinterAdminMenu adminMenu;
    private CalendarMenu calendar;
    private WinterPlayerMenu playerMenu;
    private WinterLists lists;
    WinterLists lists() { return lists; }
    private SnowballDuels.Settings snowballSettings = SnowballDuels.Settings.DEFAULTS;
    private SnowballFight snowball;
    private at.vystorm.winter.storage.SledRuns sledRuns;
    private CommunityMissions missions;
    private at.vystorm.winter.world.Snowfall snowfall;
    /** The Core hub; set first thing in onEnable. */
    private API core;
    private TaskGroup tasks;
    /** Folia (1.36.0): the snow and ice engine and other world work from one timer stay off, see {@link #regionThreaded()}. */
    private boolean regionThreaded;
    private Lang lang;
    private RewardPouch gifts;
    private volatile SeasonCalendar.State season;
    private volatile Set<UUID> activeWorlds = Set.of();
    private volatile String holiday = "NONE";
    private long revision;
    private long generation;
    private boolean failed;
    private int seconds;
    private ZonedDateTime previousClock;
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
            describeSwitches();
            try {
                if (on(WinterSwitches.Feature.TUTORIAL)) core.registerTutorial(owner);
            } catch (RuntimeException noTutorial) {
                getLogger().fine("Tutorial not registered: " + noTutorial);
            }
            gifts = core.loot().pouches().open(owner, core, "winter");
            state = new WinterState(getDataFolder().toPath().resolve("state.json"), core.data().files());
            legacyJournal = LegacyJournal.open(getDataFolder().toPath().resolve("blocks.jsonl"));
            ChunkRecordStorage chunkData = WinterTerrain.chunkStorage(owner);
            journal = new TrackedBlocks(chunkData, legacyJournal, session(), message -> getLogger().warning(message));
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
            Throwable noEditEvents = regionThreaded ? null : editAware(CoreApi.has("blocks-edited-event"), () -> at.vystorm.winter.world.EditAware.register(owner, core, terrain));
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
                WinterPlaceholders.register(core.placeholders(), owner, lang, placeholderSource());
            } catch (RuntimeException unavailable) {
                getLogger().warning("Placeholders not registered: " + unavailable);
            }
            rankingsReady = hubMode.allows("rankings");
            if (rankingsReady) applyRankings();
            core.command().register(owner, lang, commandSpec(this));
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
    private void startTasks() {
        tasks.timer(1, 1, () -> {
            if (!failed && !regionThreaded) terrain.cycle();
            // Permanent blizzard zones (1.32.0) on the same timer, every PERIOD_TICKS ticks
            if (!failed && blizzardEffects != null && ++blizzardTicks % at.vystorm.winter.world.BlizzardEffects.PERIOD_TICKS == 0
                    && on(WinterSwitches.Feature.BLIZZARD_ZONES)) blizzardEffects.tick();
        });
        if (coldLoop != null) tasks.timer(5, 10, () -> coldLoop.tick());
        // Frostbites (1.34.0) only where the server has them (Minecraft 26.4 and newer); no timer at all before.
        if (frostbites != null && at.vystorm.winter.world.Frostbites.available())
            tasks.timer(11, at.vystorm.winter.world.Frostbites.PERIOD_TICKS, () -> { if (!failed) frostbites.tick(); });
        if (building != null) tasks.timer(3, 20, this::tickBuilding);
        if (aurora != null) tasks.timer(13, at.vystorm.winter.world.Aurora.PERIOD_TICKS, () -> { if (!failed) aurora.tick(); });
        tasks.timer(1, 20, () -> {
            if (!failed) {
                refresh();
                if (storms != null) storms.tick();
                if (weather != null) weather.tick();
                if (events != null && hubMode.allows("world-events") && seconds++%30 == 0) events.tick();
                celebration();
                if (snowball != null) snowball.tick();
            }
        });
        tasks.timer(9, at.vystorm.winter.world.Snowfall.PERIOD_TICKS, () -> {
            // Folia: each player's flakes on his own thread (at once on Paper)
            if (!failed) for (Player player : Bukkit.getOnlinePlayers()) PlayerThreads.run(this, player, () -> snowfall.tick(List.of(player)));
        });
        if (snowball != null) tasks.timer(600, 600, () -> snowball.save());
        if (legacyJournal != null) tasks.timer(1200, 1200, legacyJournal::saveLater);
        if (lamps != null) tasks.timer(7, lamps.periodTicks(), () -> {
            if (!failed) lamps.tick();
        });
    }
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

    boolean on(WinterSwitches.Feature feature) {
        return switches().on(feature);
    }
    /** Answers a command of a switched-off feature with the one shared message; true when the feature is off. */
    boolean off(CommandSender sender, boolean on) {
        if (on) return false;
        lang.send(sender, WinterSwitches.OFF_MESSAGE);
        return true;
    }
    /**
     * Answers a command or button whose own switch is on but which needs the switch at {@code path}, when that one is
     * off: the message names it. True when it is off.
     */
    boolean needs(CommandSender sender, boolean on, String path) {
        if (on) return false;
        lang.send(sender, WinterSwitches.NEEDS_MESSAGE, "name", lang.plain(sender, WinterSwitches.labelKey(path)), "switch", path);
        return true;
    }
    /** Same as {@link #needs(CommandSender, boolean, String)} for a switch read with the last load. */
    boolean needs(CommandSender sender, String path) {
        return needs(sender, switches().onPath(path), path);
    }
    /** For panels: null while the switch at {@code path} is on, else the plain "needs" text naming it. */
    String needsText(CommandSender sender, String path) {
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
    /**
     * Gives every switch a readable name and a one-line description in the admin's language for
     * {@code /vadmin features} and declares the older booleans with other names as features, so their keys keep
     * working unchanged.
     */
    private void describeSwitches() {
        try {
            var config = core.settings().config();
            for (String path : WinterSwitches.allPaths()) {
                String label = lang.ref(WinterSwitches.labelKey(path));
                String description = lang.ref(WinterSwitches.descriptionKey(path));
                if (WinterSwitches.DECLARED.contains(path)) config.feature(owner, path, label, description);
                else config.label(owner, path, label, description);
            }
            for (String path : List.of("hub-mode.enabled", "hub-mode.keep"))
                config.activation(owner, path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
            config.activation(owner, "tutorial.enabled", Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RELOAD);
        } catch (RuntimeException | LinkageError unavailable) {
            getLogger().fine("Feature switch descriptions unavailable: " + unavailable);
        }
    }
    /** What the {@code winter} placeholders read; every value is looked up at call time. */
    private WinterPlaceholders.Source placeholderSource() {
        WinterPlugin p = this;
        return new WinterPlaceholders.Source() {
            public SeasonCalendar.State season() { return p.season; }
            public String holiday() { return p.holiday; }
            public LocalDate date() { return p.state == null ? null : p.date(); }
            public Set<UUID> activeWorlds() { return p.activeWorlds; }
            public Integer daysToMilestone() {
                if (p.settings == null || p.state == null || p.failed || p.state.data().thaw) return null;
                LocalDate today = p.date();
                return p.settings.calendar().nextMilestone(today).map(m -> (int) java.time.temporal.ChronoUnit.DAYS.between(today, m.date())).orElse(null);
            }
            public boolean holidaysOn() { return p.on(WinterSwitches.Feature.HOLIDAYS); }
            public boolean coldOn() { return p.cold.enabled() && p.coldLoop != null; }
            public boolean reserveOn() { return p.reserve.enabled(); }
            public double cold(UUID id) { return p.coldLoop.level(id); }
            public double warmth(UUID id) { return p.coldLoop.reserve(id); }
            public int protection(Player player) { return p.coldLoop.protection(player); }
            public boolean snowballOn() { return p.snowballSettings.enabled() && p.snowball != null; }
            public int[] snowball(UUID id) {
                int season = p.snowball.season();
                var row = p.snowball.scores().row(id, season);
                return new int[]{row.hits(), row.wins(), p.snowball.scores().rank(id, season)};
            }
            public boolean calendarOn() { return p.calendarSettings != null && p.calendarSettings.enabled() && p.calendarStore != null; }
            public int[] calendar(UUID id) {
                LocalDate today = LocalDate.now(p.settings.zone());   // the calendar follows the real date only
                var opened = p.calendarStore.opened(id, today.getYear());
                return new int[]{opened.size(), AdventCalendar.waiting(today, opened, p.calendarSettings.catchUp())};
            }
        };
    }
    private at.vystorm.winter.world.SnowZones zones;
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
    private WinterBuilding building;
    /** Snow-free building (1.28.0); null before the start. */
    WinterBuilding building() {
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
    private void tickBuilding() {
        if (building != null && !failed) building.tick();
    }
    /** {@code /winter build}: the player's snow-free area on or off (the same switch as in the Winter menu). */
    void commandBuild(Player player) {
        if (off(player, building != null && building.enabled())) return;
        WinterBuilding.Answer answer = building.toggle(player);
        lang.send(player, answer.key(), answer.placeholders());
    }
    public at.vystorm.winter.world.Snowfall snowfall() {
        return snowfall;
    }
    /** Value for the admin slider: 0 when the falling snow is off. */
    int snowfallSlider() {
        var s = snowfall == null ? null : snowfall.settings();
        return s == null || !s.enabled() ? 0 : s.amount();
    }
    /** {@code /winter snowfall}: the player switches the falling snow around himself on or off. */
    void commandSnowfall(Player player) {
        if (off(player, snowfall != null && snowfall.settings().enabled())) return;
        lang.send(player, snowfall.toggle(player) ? "snowfall-on" : "snowfall-off");
    }
    void commandSpot(org.bukkit.command.CommandSender sender, String action, String name, Integer radius) {
        if (!admin(sender) || off(sender, on(WinterSwitches.Feature.SPOTS))) return;
        try {
            switch (action) {
                case "add" -> {
                    if (!(sender instanceof Player player)) {
                        lang.send(sender, "sled.players-only");
                        return;
                    }
                    String key = name.toLowerCase(java.util.Locale.ROOT);
                    if (!key.matches("[a-z0-9_-]{1,32}")) {
                        lang.send(sender, "spot-invalid");
                        return;
                    }
                    int r = Math.max(8, Math.min(2000, radius == null ? 64 : radius));
                    var spot = new SnowZones.Spot(player.getWorld().getUID(), player.getLocation().getBlockX(), player.getLocation().getBlockZ(), r);
                    editSpot(sender, key, spot);
                }
                case "remove" -> editSpot(sender, name.toLowerCase(Locale.ROOT), null);
                default -> {
                    if (zones.spots().isEmpty()) {
                        lang.send(sender, "spot-none");
                        return;
                    }
                    lang.send(sender, "spot-list", "spots", String.join(", ", zones.spots().entrySet().stream().map(e -> e.getKey() + " (" + spotLocation(e.getValue()) + ")").toList()));
                }
            }
        } catch (RuntimeException failure) {
            storageFailure(failure);
        }
    }

    private static String worldName(UUID id) { World w = Bukkit.getWorld(id); return w == null ? id.toString() : w.getName(); }

    static String spotLocation(SnowZones.Spot spot) {
        World world = Bukkit.getWorld(spot.world());
        return (world == null ? spot.world().toString() : world.getName()) + " " + spot.x() + ", " + spot.z() + ", r" + spot.radius();
    }

    private void editSpot(CommandSender sender, String key, SnowZones.Spot replacement) {
        var previous = zones.spots().get(key);
        if (previous == null && replacement == null) {
            lang.send(sender, "spot-missing", "name", key);
            return;
        }
        var snapshot = Map.copyOf(zones.spots());
        Runnable apply = () -> {
            if (!admin(sender) || off(sender, on(WinterSwitches.Feature.SPOTS))) return;
            if (!snapshot.equals(zones.spots())) { lang.send(sender, "panel-unavailable"); return; }
            try {
                if (replacement == null) {
                    zones.remove(key);
                    lang.send(sender, "spot-removed", "name", key);
                } else {
                    zones.add(key, replacement);
                    lang.send(sender, "spot-added", "name", key, "radius", replacement.radius());
                }
                if (terrain != null) {
                    if (previous != null) terrain.prioritize(previous.world(), 0, 0, -1);
                    if (replacement != null) terrain.prioritize(replacement.world(), 0, 0, -1);
                }
            } catch (java.io.IOException failure) { storageFailure(failure); }
        };
        List<String> details = new ArrayList<>();
        if (previous != null) details.add(lang.plain(sender, replacement == null ? "spot-confirm-remove" : "spot-confirm-replace",
                "spot", key, "old", spotLocation(previous), "new", replacement == null ? "" : spotLocation(replacement)));
        if (sender instanceof Player && settings != null && getConfig().getBoolean("season-spots.only-inside", true)) {
            if (previous != null && settings.worlds().contains(worldName(previous.world())) && (replacement == null || !previous.world().equals(replacement.world()))
                    && snapshot.values().stream().filter(s -> s.world().equals(previous.world())).count() == 1)
                details.add(lang.plain(sender, "spot-last", "world", worldName(previous.world())));
            if (replacement != null && settings.worlds().contains(worldName(replacement.world())) && snapshot.values().stream().noneMatch(s -> s.world().equals(replacement.world())))
                details.add(lang.plain(sender, "spot-first", "world", worldName(replacement.world())));
        }
        if (details.isEmpty()) apply.run();
        else confirmAdmin(sender, String.join(" ", details), apply);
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
    /** Admin menu: jumps to the first day of the following season. */
    void nextSeason(Player player) {
        LocalDate today = date();
        LocalDate next = clock().next(today, season.intensity() > 0, settings.calendar().nextStart(today));
        if (!setDate(player, next.toString())) return;
        lang.send(player, "season-now", "season", lang.text(player, "season-name-" + seasonNow().season().name().toLowerCase(java.util.Locale.ROOT)));
    }
    String phaseName() {
        return season.phase();
    }
    String modeName() {
        return failed ? "FAULTED" : state.data().thaw ? "THAW" : state.data().manualDate == null ? "CALENDAR" : "MANUAL";
    }
    long strengthPercent() {
        return Math.round(season.intensity() * 100);
    }
    boolean hasOverride() { return state != null && (state.data().manualDate != null || state.data().thaw); }
    boolean manualDate() {
        return state != null && state.data().manualDate != null;
    }
    public SnowballDuels.Settings snowballSettings() {
        return snowballSettings;
    }
    CalendarMenu calendarMenu() {
        return calendar;
    }
    SnowballFight snowballFight() {
        return snowball;
    }
    /** {@code /winter} without arguments: players get the Winter menu (1.28.0), the console the status lines. */
    void commandRoot(CommandSender sender) {
        if (sender instanceof Player player && playerMenu != null) guarded(player, () -> playerMenu.open(player));
        else commandStatus(sender);
    }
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

    private at.vystorm.winter.season.LocalSeasons locals;
    private at.vystorm.winter.world.BlizzardZones blizzards;
    private at.vystorm.winter.world.BlizzardEffects blizzardEffects;
    private SeasonMenus seasonMenus;
    private int blizzardTicks;

    /** The seasons of all places; null before the start. */
    public at.vystorm.winter.season.LocalSeasons locals() { return locals; }
    /** Permanent blizzard zones while their switch is on, else null. */
    public at.vystorm.winter.world.BlizzardZones blizzards() { return on(WinterSwitches.Feature.BLIZZARD_ZONES) ? blizzards : null; }
    /** The zones also while their switch is off (menus and commands answer the off message themselves). */
    at.vystorm.winter.world.BlizzardZones blizzardStore() { return blizzards; }
    SeasonMenus seasonMenus() { return seasonMenus; }

    /** Reads the season settings of the worlds and hands the places to the season lookup (start and reload). */
    void configureLocals() {
        if (locals == null) return;
        var clock = clock();
        Map<String, at.vystorm.winter.season.SeasonRules.Rule> worlds = new HashMap<>();
        var section = runtimeConfig().getConfigurationSection("seasons.worlds");
        if (section != null) for (String name : section.getKeys(false)) {
            var own = section.getConfigurationSection(name);
            if (own == null) continue;
            var rule = at.vystorm.winter.season.SeasonRules.Rule.read(own.getValues(false));
            if (!rule.isEmpty()) worlds.put(name, rule);
        }
        locals.configure(at.vystorm.winter.season.SeasonRules.global(clock.enabled(), clock.mode()), worlds, settings.calendar(), clock.anchor());
        locals.places(on(WinterSwitches.Feature.SPOTS) ? zones : null, blizzards());
        if (state != null) locals.day(date());
    }

    /** Changes whenever a place's season may have changed (for the terrain's done chunks). */
    public long localsRevision() { return locals == null ? 0 : locals.revision(); }

    private at.vystorm.winter.season.SeasonRules.Local fromGlobal() {
        double intensity = season == null ? 0 : season.intensity();
        var now = season == null || state == null ? new SeasonClock.Now(SeasonClock.Season.WINTER, 0.5) : seasonNow();
        return new at.vystorm.winter.season.SeasonRules.Local(now.season(), now.progress(), intensity, season == null ? "OFF" : season.phase(),
                clock().enabled(), intensity, true, 1);
    }
    private static final at.vystorm.winter.season.SeasonRules.Local THAWING =
            new at.vystorm.winter.season.SeasonRules.Local(SeasonClock.Season.WINTER, 1, 0, "THAW", false, 0, false, 0);

    /** The season of a ground column (blizzard zones at any height); a forced thaw is no winter anywhere. */
    public at.vystorm.winter.season.SeasonRules.Local localColumn(World world, double x, double z) {
        if (state != null && state.data().thaw) return THAWING;
        return locals == null ? fromGlobal() : locals.column(world.getUID(), x, z);
    }

    /** The season at a position. */
    public at.vystorm.winter.season.SeasonRules.Local localAt(Location where) {
        if (state != null && state.data().thaw) return THAWING;
        if (locals == null || where.getWorld() == null) return fromGlobal();
        return locals.at(where.getWorld().getUID(), where.getX(), where.getY(), where.getZ());
    }

    /** A place without winter (a spot or world with another season) although its world's winter is active (1.32.0). */
    public boolean noWinterAt(Player player) {
        return locals != null && !localAt(player.getLocation()).winter();
    }

    /** The blizzard zone a player stands in, if any (switch on, no forced thaw). */
    public Optional<at.vystorm.winter.world.BlizzardZones.Zone> blizzardAt(Player player) {
        var zones = blizzards();
        if (zones == null || state != null && state.data().thaw) return Optional.empty();
        Location at = player.getLocation();
        return zones.at(player.getWorld().getUID(), at.getX(), at.getY(), at.getZ()).map(Map.Entry::getValue);
    }

    /** Winter somewhere in the world (terrain frost and snow passes). */
    public boolean winterSomewhere(World world) {
        return world != null && (locals == null ? season.intensity() > 0 : locals.winterSomewhere(world.getUID()));
    }
    /** Snow or plants have work somewhere in the world. */
    public boolean workSomewhere(World world) {
        return world != null && (locals == null ? season.intensity() > 0 || clock().enabled() : locals.workSomewhere(world.getUID()));
    }
    /** The year-round plants grow somewhere in the world. */
    public boolean plantsSomewhere(World world) {
        return world != null && (locals == null ? clock().enabled() && season.intensity() <= 0 : locals.plantsSomewhere(world.getUID()));
    }
    /** Winter strength of the world itself and its spots: drives its weather and storms. */
    public double worldIntensity(World world) {
        return locals == null ? season.intensity() : locals.worldIntensity(world.getUID());
    }
    /** The phase of the world's own season (OFF, FROST, WINTER, THAW). */
    public String worldPhase(World world) {
        return locals == null ? season.phase() : locals.world(world.getUID()).phase();
    }
    /** True when only some spots or blizzard zones of the world have winter, not the world itself (weather view). */
    public boolean islandsOnly(World world) {
        return locals != null && locals.islandsOnly(world.getUID());
    }

    /**
     * A blizzard zone as a Core region: a cylinder of kind {@code winter-blizzard}. It opts in to Winter's own snow with
     * the region flag ({@code protection.region-flag}), or Winter would treat it like any protected Core region and keep
     * it snow-free.
     */
    static Vystorm.vystorm_core.region.Region blizzardRegion(String name, at.vystorm.winter.world.BlizzardZones.Zone z, String owner, String flag) {
        return Vystorm.vystorm_core.region.Region.of(at.vystorm.winter.world.BlizzardZones.REGION_KIND, name,
                        new Vystorm.vystorm_core.region.RegionShape.Cylinder(z.world(), z.x(), z.z(), z.radius(), z.minY(), z.maxY()))
                .withOwner(owner).withAttributes(Map.of("name", name)).withFlags(Map.of(flag, true));
    }

    /** Announces the blizzard zones to Core's region service (kind winter-blizzard) so other plugins and /vregion see them. */
    void syncBlizzardRegions() {
        if (core == null || blizzards == null) return;
        try {
            List<Vystorm.vystorm_core.region.Region> regions = new ArrayList<>();
            if (on(WinterSwitches.Feature.BLIZZARD_ZONES)) blizzards.zones().forEach((name, z) -> regions.add(blizzardRegion(name, z, getName(), settings.regionFlag())));
            core.area().regions().sync(owner, at.vystorm.winter.world.BlizzardZones.REGION_KIND, regions);
        } catch (RuntimeException | LinkageError unavailable) {
            getLogger().fine("Blizzard zones not announced to Core regions: " + unavailable);
        }
    }
    public LocalDate date() {
        return state.data().manualDate == null ? LocalDate.now(settings.zone()) : LocalDate.parse(state.data().manualDate);
    }
    public void refresh() {
        LocalDate date = date();
        var next = settings.calendar().at(date);
        var clock = clock();
        if (clock.enabled() && clock.mode() != SeasonClock.Mode.REAL) {
            var now = clock.at(date, false);
            var run = now.season() == SeasonClock.Season.WINTER ? settings.calendar().at(settings.calendar().winterDate(now.progress())) : new SeasonCalendar.State(0, "OFF", 0, null, 0);
            next = new SeasonCalendar.State(run.intensity(), run.phase(), next.seasonYear(), next.holiday(), next.adventWeek());
        }
        if (state.data().thaw) next = new SeasonCalendar.State(0, "THAW", next.seasonYear(), next.holiday(), next.adventWeek());
        season = next;
        holiday = holidayFor(date, next);
        if (locals != null) locals.day(date);
        revision++;
        Set<UUID> ids = new HashSet<>();
        for (World world : Bukkit.getWorlds()) if (controls(world)) ids.add(world.getUID());
        activeWorlds = Set.copyOf(ids);
    }
    private String holidayFor(LocalDate date, SeasonCalendar.State s) {
        MonthDay md = MonthDay.from(date);
        boolean range = settings.christmasStart().compareTo(settings.christmasEnd()) <= 0
                ? md.compareTo(settings.christmasStart()) >= 0 && md.compareTo(settings.christmasEnd()) <= 0
                : md.compareTo(settings.christmasStart()) >= 0 || md.compareTo(settings.christmasEnd()) <= 0;
        if (settings.christmas() && range) return "CHRISTMAS";
        if (settings.newYear() && s.holiday().equals("NEW_YEAR")) return "NEW_YEAR";
        if (settings.advent() && s.holiday().equals("ADVENT")) return "ADVENT";
        return "NONE";
    }
    /**
     * One id per server process, the same after a plugin reload in that process: a chunk record marked by another
     * run was read back from the saved world.
     */
    private static UUID session() {
        return UUID.fromString((String)System.getProperties().computeIfAbsent("vystorm.winter.session", unused -> UUID.randomUUID().toString()));
    }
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
    /** The chat countdown runs in the last ten seconds of December, unless {@code holidays.countdown.enabled} is false. */
    static boolean countdownShown(long remaining, int month, boolean switchOn) {
        return switchOn && remaining >= 1 && remaining <= 10 && month == 12;
    }
    private void celebration() {
        ZonedDateTime now = ZonedDateTime.now(settings.zone());
        ZonedDateTime previous = previousClock;
        previousClock = now;
        if (previous == null || state.data().manualDate != null || !settings.newYear()) return;
        ZonedDateTime midnight = LocalDate.of(now.getYear() + (now.getMonthValue() == 12 ? 1 : 0), 1, 1).atStartOfDay(settings.zone());
        long remaining = Duration.between(now.withNano(0), midnight).getSeconds();
        if (countdownShown(remaining, now.getMonthValue(), on(WinterSwitches.Feature.COUNTDOWN)))
            for (Player player : Bukkit.getOnlinePlayers()) if (settings.includes(player.getWorld()))
                PlayerThreads.run(this, player, () -> lang.actionBar(player, "countdown", "seconds", remaining));
        boolean celebrate = false;
        if (HolidayRules.crossedNewYear(previous, now)) {
            try {
                celebrate = state.celebrate(now.getYear());
            } catch (RuntimeException failure) {
                storageFailure(failure);
                return;
            }
        }
        if (celebrate) {
            for (Player player : Bukkit.getOnlinePlayers()) if (settings.includes(player.getWorld())) PlayerThreads.run(this, player, () -> {
                // Fireworks and a sound are the cue; the chat line only with event-chat.enabled.
                if (eventChat()) lang.send(player, "new-year"); else lang.actionBar(player, "new-year");
                try { player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8F, 1.0F); } catch (RuntimeException | LinkageError noSound) { /* optional cue */ }
            });
            if (settings.fireworks()) for (World world : Bukkit.getWorlds()) if (settings.includes(world)) {
                Location at = world.getSpawnLocation().add(0, 12, 0);
                // Folia: the spawn area's own thread draws them (at once on Paper)
                Runnable show = () -> {
                    if (world.isChunkLoaded(at.getBlockX()>>4, at.getBlockZ()>>4)) {
                        world.spawnParticle(Particle.FIREWORK, at, 160, 6, 5, 6, 0.12);
                        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 2, 1);
                    }
                };
                if (tasks == null || !regionThreaded) show.run(); else tasks.region(at, show);
            }
        }
    }
    // ---- command --------------------------------------------------------------------------------------------------

    /**
     * {@code /winter} as a Vystorm Core command tree (Core 0.45.0): names, aliases, usage and help come from
     * {@code commands.winter.*} in the language files ({@code /winterzeit kalender}, {@code /冬季 雪球}); English always
     * works, also from the console and for the acceptance harness. Without arguments it shows the status. {@code p} may be
     * a mock or {@code null} in tests that only look at names and help.
     */
    static Vystorm.vystorm_core.commands.CommandSpec commandSpec(WinterPlugin p) {
        // Subcommands of switched-off features are left out of tab completion and help. Core asks the condition at every
        // completion, so a switch changed with /winter reload applies at once; the command still answers the off message.
        // Each node is gated on its OWN switch only: Core does not run a hidden node at all, so duel, surrender and sled
        // stay listed when only snowball fights or sledding are off, and then answer which switch they need.
        return Vystorm.vystorm_core.commands.CommandSpec.command("winter").aliases("vwinter")
                .executes(ctx -> p.commandRoot(ctx.sender()))
                .sub("status", s -> s.executes(ctx -> p.commandStatus(ctx.sender()))
                        .sub("damaged", l -> l.permission("winter.admin").executes(ctx -> p.damagedChunks(ctx.sender()))))
                .sub("missions", s -> hide(p, s, sw -> sw.on("community-missions.enabled")).permission("winter.missions").playerOnly().executes(ctx -> p.commandMissions(ctx.player())))
                .sub("warmth", s -> hide(p, s, sw -> sw.on("cold.enabled")).playerOnly().executes(ctx -> p.commandWarmth(ctx.player())))
                .sub("preview", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS)).permission("winter.admin").arg(dateArg(p)).executes(ctx -> p.commandPreview(ctx.sender(), ctx.get("date"))))
                .sub("setdate", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS)).permission("winter.admin").arg(dateArg(p)).executes(ctx -> p.commandSetDate(ctx.sender(), ctx.get("date"))))
                .sub("resume", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DATE_TOOLS) || p.hasOverride()).permission("winter.admin").executes(ctx -> p.commandResume(ctx.sender())))
                .sub("thaw", s -> s.permission("winter.admin").executes(ctx -> p.commandThaw(ctx.sender())))
                .sub("admin", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.ADMIN_MENU)).permission("winter.admin").playerOnly().executes(ctx -> p.commandAdmin(ctx.player())))
                .sub("lamp", s -> hide(p, s, sw -> sw.on("lamps.enabled")).permission("winter.admin").playerOnly().executes(ctx -> p.guarded(ctx.sender(), () -> p.lamps.toggle(ctx.player())))
                        .sub("add", l -> l.executes(ctx -> p.guarded(ctx.sender(), () -> p.lamps.select(ctx.player(), true))))
                        .sub("remove", l -> l.executes(ctx -> p.guarded(ctx.sender(), () -> p.lamps.select(ctx.player(), false)))))
                .sub("reload", s -> s.permission("winter.admin").executes(ctx -> p.commandReload(ctx.sender())))
                .sub("claim", s -> s.playerOnly().visibleWhen(sender -> sender.hasPermission("winter.claim")).executes(ctx -> p.claim(ctx.sender())))
                .sub("claims", s -> s.visibleWhen(sender -> sender.hasPermission(sender instanceof Player ? "winter.claim" : "winter.admin")).executes(ctx -> p.commandClaims(ctx.sender())))
                .sub("calendar", s -> hide(p, s, sw -> sw.on("advent-calendar.enabled")).permission(CalendarMenu.PERMISSION).playerOnly().executes(ctx -> p.commandCalendar(ctx.player())))
                .sub("snowball", s -> hide(p, s, sw -> sw.on("snowball-fight.enabled")).permission(SnowballFight.PERMISSION).playerOnly().executes(ctx -> p.commandSnowball(ctx.player()))
                        .sub("invites", l -> l.executes(ctx -> p.snowball.invitations(ctx.player()))))
                .sub("duel", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DUELS)).permission(SnowballFight.PERMISSION).playerOnly()
                        .arg(Vystorm.vystorm_core.commands.Arg.word("player").suggests((ctx, prefix) -> {
                            Player player = ctx.player();
                            if (p == null || p.snowball == null || player == null || !p.snowball.active(player)) return List.of();
                            return Bukkit.getOnlinePlayers().stream().filter(o -> o != player && player.canSee(o) && p.snowball.active(o))
                                    .map(Player::getName).sorted().toList();
                        }))
                        .executes(ctx -> p.commandDuel(ctx.player(), ctx.get("player"))))
                .sub("surrender", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.DUELS)).permission(SnowballFight.PERMISSION).playerOnly().executes(ctx -> p.commandSurrender(ctx.player())))
                .sub("storm", s -> hide(p, s, sw -> sw.on("storms.enabled")).executes(ctx -> p.commandStorm(ctx.sender(), null))
                        .sub("effects", l -> l.playerOnly().permission("winter.snowfall").executes(ctx ->
                                p.lang.send(ctx.player(), p.snowfall.toggle(ctx.player()) ? "storm-effects-full" : "storm-effects-reduced")))
                        .sub("pause", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.integer("minutes", 1, 1440))
                                .arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.pauseWeather(ctx.sender(), ctx.get("minutes"), ctx.getOr("world", null))))
                        .sub("snowstorm", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "snowstorm", ctx.getOr("world", null))))
                        .sub("blizzard", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "blizzard", ctx.getOr("world", null))))
                        .sub("stop", l -> l.permission("winter.admin").arg(Vystorm.vystorm_core.commands.Arg.word("world").optional())
                                .executes(ctx -> p.commandStorm(ctx.sender(), "stop", ctx.getOr("world", null)))))
                .sub("build", s -> hide(p, s, sw -> sw.on("build-mode.enabled")).permission("winter.build").playerOnly().executes(ctx -> p.commandBuild(ctx.player())))
                .sub("snowfall", s -> hide(p, s, sw -> sw.on("snowfall.enabled")).permission("winter.snowfall").playerOnly().executes(ctx -> p.commandSnowfall(ctx.player())))
                .sub("spot", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.SPOTS)).permission("winter.admin").executes(ctx -> p.commandSpot(ctx.sender(), "list", null, null))
                        .sub("list", l -> l.executes(ctx -> p.commandSpot(ctx.sender(), "list", null, null)))
                        .sub("add", l -> l.playerOnly().arg(spotArg(p)).arg(Vystorm.vystorm_core.commands.Arg.integer("radius", 8, 2000).suggests((ctx, prefix) -> List.of("8", "64", "2000")).optional())
                                .executes(ctx -> p.commandSpot(ctx.sender(), "add", ctx.get("spot"), ctx.<Integer>getOr("radius", null))))
                        .sub("remove", l -> l.arg(spotArg(p)).executes(ctx -> p.commandSpot(ctx.sender(), "remove", ctx.get("spot"), null))))
                .sub("season", s -> s.permission("winter.admin").executes(ctx -> p.commandSeason(ctx.sender(), null, null, null, null))
                        .sub("menu", l -> l.playerOnly().executes(ctx -> p.commandSeason(ctx.sender(), "menu", null, null, null)))
                        .sub("world", l -> l.arg(worldArg()).arg(seasonKeyArg()).arg(seasonValueArg())
                                .executes(ctx -> p.commandSeason(ctx.sender(), "world", ctx.get("world"), ctx.get("key"), ctx.get("value"))))
                        .sub("spot", l -> l.arg(spotArg(p)).arg(seasonKeyArg()).arg(seasonValueArg())
                                .executes(ctx -> p.commandSeason(ctx.sender(), "spot", ctx.get("spot"), ctx.get("key"), ctx.get("value")))))
                .sub("blizzard", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.BLIZZARD_ZONES)).permission("winter.admin")
                        .executes(ctx -> p.commandBlizzard(ctx.sender(), "list", null, null, null))
                        .sub("list", l -> l.executes(ctx -> p.commandBlizzard(ctx.sender(), "list", null, null, null)))
                        .sub("menu", l -> l.playerOnly().executes(ctx -> p.commandBlizzard(ctx.sender(), "menu", null, null, null)))
                        .sub("add", l -> l.playerOnly().arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.integer("radius", 4, 500).suggests((ctx, prefix) -> List.of("16", "32", "64")).optional())
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "add", ctx.get("zone"), ctx.<Integer>getOr("radius", null) == null ? null : String.valueOf(ctx.<Integer>getOr("radius", null)), null)))
                        .sub("remove", l -> l.arg(blizzardArg(p)).executes(ctx -> p.commandBlizzard(ctx.sender(), "remove", ctx.get("zone"), null, null)))
                        .sub("set", l -> l.arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.word("key").suggests((ctx, prefix) ->
                                        Arrays.stream(at.vystorm.winter.world.BlizzardZones.Key.values()).map(at.vystorm.winter.world.BlizzardZones.Key::path).toList()))
                                .arg(Vystorm.vystorm_core.commands.Arg.word("value").suggests((ctx, prefix) -> List.of("0", "0.5", "1", "100", "true", "false")))
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "set", ctx.get("zone"), ctx.get("key"), ctx.get("value"))))
                        .sub("preset", l -> l.arg(blizzardArg(p)).arg(Vystorm.vystorm_core.commands.Arg.word("preset").suggests((ctx, prefix) -> List.of("light", "strong", "extreme")))
                                .executes(ctx -> p.commandBlizzard(ctx.sender(), "preset", ctx.get("zone"), ctx.get("preset"), null))))
                .sub("sled", s -> hide(p, s, sw -> sw.on(WinterSwitches.Feature.SLED_RUNS)).permission("winter.sled").executes(ctx -> p.commandSled(ctx.sender(), "list", null))
                        .sub("list", l -> l.executes(ctx -> p.commandSled(ctx.sender(), "list", null)))
                        .sub("top", l -> l.arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "top", ctx.get("run"))))
                        .sub("create", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "create", ctx.get("run"))))
                        .sub("finish", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "finish", ctx.get("run"))))
                        .sub("delete", l -> l.permission("winter.admin").arg(sledArg(p)).executes(ctx -> p.commandSled(ctx.sender(), "delete", ctx.get("run")))))
                .build();
    }
    /**
     * Lists a subcommand only while its feature is on, read from the CURRENT switches at every completion (reload
     * replaces them); it still runs and answers the shared off message. Without a plugin (tests) the node is unchanged.
     */
    private static Vystorm.vystorm_core.commands.CommandSpec.Builder hide(WinterPlugin p, Vystorm.vystorm_core.commands.CommandSpec.Builder sub,
                                                                          java.util.function.Predicate<WinterSwitches> on) {
        if (p == null) return sub;
        return sub.visibleWhen(() -> on.test(p.switches() == null ? WinterSwitches.DEFAULTS : p.switches()));
    }
    /** After a reload: sends players their command list again when a switch changed (Core 0.65.0). */
    static void switchesReloaded(Vystorm.vystorm_core.commands.CoreCommandsInterface commands, WinterSwitches before, WinterSwitches after) {
        if (commands != null && !java.util.Objects.equals(before, after)) commands.refresh();
    }
    /** Duels need {@code snowball-fight.enabled} and {@code snowball-fight.duels.enabled}. */
    boolean duelsOn() {
        return (snowballSettings == null || snowballSettings.enabled()) && on(WinterSwitches.Feature.DUELS);
    }

    // ---- rankings winter:snowball-hits and winter:snowball-wins (1.26.0, Core 0.67.0) ----

    /** Set once the placeholders are registered at start; a refusal is logged once per run. */
    private boolean rankingsReady, rankingsRefused;

    /** {@code winter:snowball-hits}: {@code rankings.enabled} and snowball fights on. */
    boolean hitsRanked() {
        return on(WinterSwitches.Feature.RANKINGS) && (snowballSettings == null || snowballSettings.enabled());
    }

    /** {@code winter:snowball-wins}: {@code rankings.enabled} and duels on. */
    boolean winsRanked() {
        return on(WinterSwitches.Feature.RANKINGS) && duelsOn();
    }

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    void applyRankings() {
        if (core == null) return;
        Throwable refused = rankings(CoreApi.has("placeholder-rankings"), owner, core::placeholders, hitsRanked(), winsRanked(),
                () -> snowball == null || season == null ? List.of() : snowball.scores().rows(snowball.season()),
                key -> lang == null ? key : lang.ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            getLogger().warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Declares (or removes) the rankings when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean hitsOn, boolean winsOn, java.util.function.Supplier<? extends Collection<SnowballScores.Row>> rows,
                              java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            WinterRankings.apply(plugin, registry.get(), hitsOn, winsOn, rows, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }
    /**
     * Follows bulk edits (Vystorm Core 0.69.0, capability {@code blocks-edited-event}): the class that names Core's event
     * is only loaded inside this check, so an older Core changes nothing. Returns the refusal, null when it worked or
     * there was nothing to do.
     */
    public static Throwable editAware(boolean coreHasEditEvent, Runnable register) {
        if (!coreHasEditEvent) return null;
        try {
            register.run();
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }
    void commandAdmin(Player player) {
        if (off(player, on(WinterSwitches.Feature.ADMIN_MENU))) return;
        guarded(player, () -> adminMenu.open(player));
    }
    private static Vystorm.vystorm_core.commands.Arg<String> spotArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("spot").suggests((ctx, prefix) ->
                p == null || p.zones == null ? List.of() : List.copyOf(p.zones.spots().keySet()));
    }
    private static Vystorm.vystorm_core.commands.Arg<String> blizzardArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("zone").suggests((ctx, prefix) ->
                p == null || p.blizzards == null ? List.of() : List.copyOf(p.blizzards.zones().keySet()));
    }
    private static Vystorm.vystorm_core.commands.Arg<String> worldArg() {
        return Vystorm.vystorm_core.commands.Arg.word("world").suggests((ctx, prefix) -> Bukkit.getWorlds().stream()
                .filter(w -> w.getEnvironment() == World.Environment.NORMAL).map(World::getName).toList());
    }
    private static Vystorm.vystorm_core.commands.Arg<String> seasonKeyArg() {
        return Vystorm.vystorm_core.commands.Arg.word("key").suggests((ctx, prefix) ->
                Arrays.stream(at.vystorm.winter.season.SeasonRules.Key.values()).map(at.vystorm.winter.season.SeasonRules.Key::path).toList());
    }
    private static Vystorm.vystorm_core.commands.Arg<String> seasonValueArg() {
        return Vystorm.vystorm_core.commands.Arg.word("value").suggests((ctx, prefix) -> List.of("inherit", "true", "false", "cycle", "spring",
                "summer", "autumn", "winter", "real", "monthly", "weekly", "0", "1", "7", "0.5"));
    }
    /** {@code /winter season [menu | world W KEY VALUE | spot S KEY VALUE]} (1.32.0). */
    void commandSeason(CommandSender sender, String kind, String name, String key, String value) {
        if (!admin(sender) || seasonMenus == null) return;
        guarded(sender, () -> {
            if (kind == null) seasonMenus.here(sender);
            else if (kind.equals("menu")) { if (sender instanceof Player player) seasonMenus.worlds(player); }
            else seasonMenus.set(sender, kind, name, key, value);
        });
    }
    /** {@code /winter blizzard [list | menu | add | remove | set | preset]} (1.32.0). */
    void commandBlizzard(CommandSender sender, String action, String name, String a, String b) {
        if (!admin(sender) || seasonMenus == null) return;
        guarded(sender, () -> {
            if (action.equals("menu")) { if (sender instanceof Player player) seasonMenus.zones(player, 0); }
            else seasonMenus.blizzard(sender, action, name, a, b);
        });
    }
    private static Vystorm.vystorm_core.commands.Arg<String> sledArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("run").suggests((ctx, prefix) -> p == null || p.sledRuns == null ? List.of() : List.copyOf(p.sledRuns.names()));
    }
    private static Vystorm.vystorm_core.commands.Arg<String> dateArg(WinterPlugin p) {
        return Vystorm.vystorm_core.commands.Arg.word("date").suggests((ctx, prefix) -> p == null ? List.of() : p.dateOptions(prefix));
    }
    /** Today and the season boundaries for the date argument (empty before startup finished). */
    List<String> dateOptions(String prefix) {
        if (settings == null || state == null) return List.of();
        return dateSuggestions(settings.calendar(), date(), prefix);
    }
    /** Runs a command action with the old error handling: bad input → "invalid", storage trouble → "faulted". */
    private void guarded(CommandSender sender, Runnable action) {
        try {
            action.run();
        } catch (java.time.DateTimeException | IllegalArgumentException failure) {
            lang.send(sender, "invalid", "reason", failure.getMessage());
        } catch (RuntimeException failure) {
            storageFailure(failure);
            lang.send(sender, "faulted");
        }
    }
    private String label(CommandSender sender, String prefix, String value) {
        return sender instanceof Player ? lang.plain(sender, prefix + value.toLowerCase(Locale.ROOT)) : value;
    }
    private void damagedChunks(CommandSender sender) {
        if (!admin(sender)) return;
        var ids = journal.damagedChunks().stream().map(c -> worldName(c.world()) + " (" + c.x() + ", " + c.z() + ")").sorted().toList();
        lang.send(sender, "damaged-list", "chunks", ids.isEmpty() ? "0" : String.join(", ", ids));
    }
    void commandStatus(CommandSender sender) {
        guarded(sender, () -> {
            lang.send(sender, "status", "date", date(), "phase", label(sender, "panel-phase-", season.phase()), "strength", Math.round(season.intensity() * 100), "holiday", label(sender, "state-", holiday), "blocks", journal.size(), "mode", label(sender, "panel-mode-", modeName()));
            if (hubMode != null && hubMode.enabled()) {
                if (hubMode.keep().isEmpty()) lang.send(sender, "status-hub-mode");
                else lang.send(sender, "status-hub-mode-keep", "features", String.join(", ", hubMode.keep()));
            }
            if (zones != null && sender instanceof Player player) {
                UUID world = player.getWorld().getUID();
                if (zones.limiting(world)) lang.send(sender, "status-spots", "count",
                        zones.spots().values().stream().filter(spot -> world.equals(spot.world())).count());
            } else if (zones != null && zones.limiting()) lang.send(sender, "status-spots", "count", zones.spots().size());
            if (building != null && building.enabled()) lang.send(sender, "status-build", "areas", building.areas().counted(),
                    "max", building.areas().settings().maxAreas(), "halos", building.areas().halos(), "cleared", building.cleared());
            if (terrain != null && terrain.limitHit() > 0) lang.send(sender, "status-tracking-limit", "limit", terrain.limitHit());
            if (terrain != null) {
                // 1.30.0: how far the terrain is, and what the work of the last second cost.
                if (terrain.timed()) {
                    long left = terrain.secondsLeft();
                    lang.send(sender, "status-terrain", "settled", terrain.settledChunks(), "loaded", terrain.loadedChunks(),
                            "left", left > 0 ? lang.plain(sender, "status-terrain-left", "seconds", left) : "");
                }
                double[] w = terrain.work();
                lang.send(sender, "status-terrain-work", "visits", Math.round(w[0]), "changes", Math.round(w[1]),
                        "millis", String.format(java.util.Locale.ROOT, "%.2f", w[2]), "apply", Math.round(w[3]), "write", Math.round(w[4]));
            }
            if (journal.legacyPending() > 0) lang.send(sender, "status-old-journal", "count", journal.legacyPending());
            if (snowfall != null) {
                var sf = snowfall.settings();
                if (sf.enabled()) lang.send(sender, "status-snowfall-on", "amount", sf.amount(), "radius", sf.radius());
                else lang.send(sender, "status-snowfall-off");
            }
            if (terrain != null) {
                var wind = settings.windBlown();
                if (on(WinterSwitches.Feature.WIND_BLOWN)) lang.send(sender, "status-wind-blown-on", "from", plainNumber(wind.from()), "angle", plainNumber(wind.angle()),
                        "rays", terrain.raysTraced(), "reads", terrain.shelterReads());
                else lang.send(sender, "status-wind-blown-off");
                lang.send(sender, "status-snow-cover", "mode", settings.terrain().cover() == at.vystorm.winter.world.SnowCover.Mode.SMOOTH ? "smooth" : "classic");
            }
            if (!failed && !state.data().thaw && season.phase().equals("OFF")) {
                LocalDate today = date(), next = sender instanceof Player ? nextWinter(today) : settings.calendar().nextStart(today);
                lang.send(sender, "next-season", "date", next, "days", java.time.temporal.ChronoUnit.DAYS.between(today, next));
            }
            if (!failed && !state.data().thaw) {
                LocalDate today = date();
                (sender instanceof Player ? milestone(today) : settings.calendar().nextMilestone(today)).ifPresent(m -> lang.send(sender, "milestone-" + m.name(), "date", m.date(),
                        "days", java.time.temporal.ChronoUnit.DAYS.between(today, m.date())));
            }
            if (sender instanceof Player player && coldLoop != null && cold.enabled() && coldLoop.level(player.getUniqueId()) > 0)
                lang.send(sender, "cold-status", "percent", Math.round(coldLoop.level(player.getUniqueId()) * 100));
            if (sender instanceof Player player && coldLoop != null && coldLoop.reserve(player.getUniqueId()) > 0)
                lang.send(sender, "warmth-status", "seconds", (int)Math.ceil(coldLoop.reserve(player.getUniqueId())));
        });
    }
    /** 20.0 -> "20", 22.5 -> "22.5". */
    static String plainNumber(double value) {
        return value == Math.rint(value) ? Long.toString((long)value) : Double.toString(value);
    }
    void commandMissions(Player player) { guarded(player, () -> missions.show(player)); }

    void commandWarmth(Player player) {
        guarded(player, () -> {
            if (failed) {
                lang.send(player, "faulted");
                return;
            }
            if (off(player, coldLoop != null && cold.enabled())) return;
            lang.send(player, "warmth-overview", "cold", Math.round(coldLoop.level(player.getUniqueId()) * 100),
                    "seconds", (int)Math.ceil(coldLoop.reserve(player.getUniqueId())), "protection", coldLoop.protection(player) * 25);
            lang.send(player, "warmth-tip");
        });
    }
    void commandCalendar(Player player) {
        guarded(player, () -> calendar.open(player));
    }
    void commandSnowball(Player player) {
        if (!off(player, snowball != null)) guarded(player, () -> snowball.stats(player));
    }

    // ---- winter storms ---------------------------------------------------------------------------------------------
    /** {@code /winter storm}: the storm in your world (running or next); admins start one or stop it. */
    private void pauseWeather(CommandSender sender, int minutes, String name) {
        if (!admin(sender) || needs(sender, weather != null, "weather.enabled")) return;
        World world = name != null ? getServer().getWorld(name) : sender instanceof Player player ? player.getWorld() : null;
        if (world == null || !settings.includes(world)) { lang.send(sender, "storm.not-here"); return; }
        weather.pause(world, minutes, sender instanceof Player player ? player.getUniqueId() : null);
        lang.send(sender, "weather-pause", "world", world.getName(), "minutes", minutes);
    }
    void commandStorm(CommandSender sender, String action, String world) {
        if (world == null) { commandStorm(sender, action); return; }
        if (storms == null || failed) { lang.send(sender, "faulted"); return; }
        if (!off(sender, storms.options().enabled())) runStorm(sender, action, getServer().getWorld(world));
    }
    void commandStorm(CommandSender sender, String action) {
        if (failed) {
            lang.send(sender, "faulted");
            return;
        }
        if (off(sender, storms != null && storms.options().enabled())) return;
        World world = sender instanceof Player player ? player.getWorld() : getServer().getWorlds().stream().findFirst().orElse(null);
        runStorm(sender, action, world);
    }
    private void runStorm(CommandSender sender, String action, World world) {
        if (world == null) { lang.send(sender, "storm.not-here"); return; }
        if (action != null) {
            if (!admin(sender)) return;
            if (world == null || !controls(world) || season.phase().equals("THAW") || !storms.options().enabled()) {
                lang.send(sender, "storm.not-here");
                return;
            }
            if (action.equals("stop")) {
                lang.send(sender, storms.stop(world) ? "storm.admin-stopped" : "storm.none-active");
                return;
            }
            storms.active(world).ifPresent(old -> storms.announceEnd(world, old));
            storms.start(world, action.equals("blizzard") ? at.vystorm.winter.world.WinterStorms.Kind.BLIZZARD : at.vystorm.winter.world.WinterStorms.Kind.SNOWSTORM);
            if (failed) { lang.send(sender, "faulted"); return; }
            lang.send(sender, "storm.admin-started", "kind", lang.plain(sender, "storm.kind." + action));
            return;
        }
        var outlook = stormOutlook(sender, world);
        lang.send(sender, outlook.key(), outlook.args());
    }

    record Outlook(String key, Object... args) {}
    Outlook stormOutlook(CommandSender sender, World world) {
        var kind = storms.active(world);
        long now = System.currentTimeMillis();
        var planned = storms.planned(world);
        if (kind.isPresent() && planned.isPresent()) return new Outlook("storm.status-active", "kind", lang.plain(sender, "storm.kind." + kind.get().key()), "minutes", Math.max(1, (planned.get().end() - now + 59_999) / 60_000));
        if (planned.isPresent()) return new Outlook("storm.status-next", "minutes", Math.max(1, (planned.get().start() - now + 59_999) / 60_000));
        return new Outlook("storm.status-none");
    }

    // ---- sledding ----------------------------------------------------------------------------------------------------

    at.vystorm.winter.world.Sledding.Options sleddingOptions() {
        return new at.vystorm.winter.world.Sledding.Options(runtimeConfig().getBoolean("sledding.enabled", true),
                Math.clamp(runtimeConfig().getDouble("sledding.speed-multiplier", 1.6), 1.0, 4.0), Math.clamp(runtimeConfig().getDouble("sledding.max-speed", 0.7), 0.1, 2.0),
                on(WinterSwitches.Feature.SLED_RUNS));
    }
    /** {@code /winter sled [list|top|create|finish|delete] [run]}. */
    void commandSled(CommandSender sender, String action, String rawName) {
        if (off(sender, on(WinterSwitches.Feature.SLED_RUNS)) || needs(sender, "sledding.enabled")) return;
        if (sledRuns == null) {
            lang.send(sender, "sled.unavailable");
            return;
        }
        String act = action == null ? "list" : action;
        String name = at.vystorm.winter.storage.SledRuns.name(rawName);
        switch (act) {
            case "list" -> {
                if (sender instanceof Player player) { lists.sleds(player, 0); return; }
                if (sledRuns.names().isEmpty()) {
                    lang.send(sender, "sled.none");
                    return;
                }
                lang.send(sender, "sled.list", "runs", String.join(", ", sledRuns.names()));
            }
            case "top" -> {
                var run = name == null ? null : sledRuns.run(name).orElse(null);
                if (run == null) {
                    lang.send(sender, "sled.unknown", "run", rawName == null ? "?" : rawName);
                    return;
                }
                if (run.best.isEmpty()) {
                    lang.send(sender, "sled.top-empty", "run", name);
                    return;
                }
                lang.send(sender, "sled.top-header", "run", name);
                for (int i = 0; i < run.best.size(); i++) lang.send(sender, "sled.top-line", "rank", i + 1, "player", run.best.get(i).name, "time", at.vystorm.winter.storage.SledRuns.format(run.best.get(i).millis));
            }
            case "create", "finish" -> {
                if (!sender.hasPermission("winter.admin")) {
                    lang.send(sender, "sled.no-permission");
                    return;
                }
                if (!(sender instanceof Player player)) {
                    lang.send(sender, "sled.players-only");
                    return;
                }
                if (name == null) {
                    lang.send(sender, "sled.bad-name");
                    return;
                }
                Location at = player.getLocation();
                if (!flags.allowed(WinterFlags.Key.SLEDDING, player, at, true)) return;
                var run = sledRuns.run(name).orElse(null);
                if (act.equals("finish") && (run == null || !at.getWorld().getName().equals(run.world))) {
                    lang.send(sender, "sled.finish-first", "run", name);
                    return;
                }
                editRun(sender, act, name, () -> {
                    if (!flags.allowed(WinterFlags.Key.SLEDDING, player, at, true)) return;
                    boolean ok = act.equals("create") ? sledRuns.start(name, at.getWorld().getName(), at.getX(), at.getY(), at.getZ())
                            : sledRuns.finish(name, at.getWorld().getName(), at.getX(), at.getY(), at.getZ());
                    if (!ok) {
                        lang.send(sender, act.equals("create") ? "sled.limit" : "sled.finish-first", "run", name);
                        return;
                    }
                    lang.send(sender, act.equals("create") ? "sled.start-set" : "sled.finish-set", "run", name);
                });
            }
            case "delete" -> {
                if (!sender.hasPermission("winter.admin")) {
                    lang.send(sender, "sled.no-permission");
                    return;
                }
                if (name == null || sledRuns.run(name).isEmpty()) lang.send(sender, "sled.unknown", "run", rawName == null ? "?" : rawName);
                else editRun(sender, act, name, () -> lang.send(sender, sledRuns.delete(name) ? "sled.deleted" : "sled.unknown", "run", name));
            }
            default -> lang.send(sender, "sled.usage");
        }
    }
    private void editRun(CommandSender sender, String action, String name, Runnable apply) {
        var run = sledRuns.run(name).orElse(null);
        if (run == null || (!action.equals("delete") && run.best.isEmpty())) { guarded(sender, apply); return; }
        var times = List.copyOf(run.best);
        var personalBests = Map.copyOf(run.personalBests);
        confirmAdmin(sender, lang.plain(sender, action.equals("delete") ? "sled-confirm-delete" : "sled-confirm-reset",
                "run", name, "count", Math.max(personalBests.size(), times.size())), () -> {
            if (!sender.hasPermission("winter.sled") || off(sender, on(WinterSwitches.Feature.SLED_RUNS)) || needs(sender, "sledding.enabled")) return;
            if (sledRuns.run(name).orElse(null) != run || !times.equals(run.best) || !personalBests.equals(run.personalBests)) lang.send(sender, "panel-unavailable");
            else apply.run();
        });
    }

    SledRuns runs() { return sledRuns; }
    void commandSurrender(Player player) {
        if (duelsRefused(player)) return;
        guarded(player, () -> snowball.surrender(player));
    }
    void commandDuel(Player player, String name) {
        if (duelsRefused(player)) return;
        guarded(player, () -> {
            Player target = Bukkit.getPlayerExact(name);
            if (target == null || !player.canSee(target)) lang.send(player, "snowball-offline");
            else snowball.challenge(player, target);
        });
    }
    /** Pending gifts are a player's own data: winter.claim is enough, admins only get the console hint. */
    void commandClaims(CommandSender sender) {
        guarded(sender, () -> {
            if (sender instanceof Player player) {
                if (!sender.hasPermission("winter.claim")) lang.send(sender, "player-only");
                else if (failed) lang.send(sender, "faulted");
                else lang.send(sender, "claims", "pending", gifts.pending(player.getUniqueId()));
                return;
            }
            if (admin(sender)) lang.send(sender, "claims-console");
        });
    }
    /** The old admin gate: permission (also checked by the command tree) and no storage fault. */
    boolean admin(CommandSender sender) {
        if (!sender.hasPermission("winter.admin")) {
            lang.send(sender, "denied");
            return false;
        }
        if (failed) {
            lang.send(sender, "faulted");
            return false;
        }
        return true;
    }
    void commandPreview(CommandSender sender, String input) {
        guarded(sender, () -> {
            if (!admin(sender) || off(sender, on(WinterSwitches.Feature.DATE_TOOLS))) return;
            LocalDate day = parseDate(input);
            if (day == null) {
                lang.send(sender, "invalid-date", "input", input);
                return;
            }
            var preview = settings.calendar().at(day);
            lang.send(sender, "preview", "date", day, "phase", label(sender, "panel-phase-", preview.phase()), "strength", Math.round(preview.intensity() * 100), "holiday", label(sender, "state-", holidayFor(day, preview)));
        });
    }
    void commandSetDate(CommandSender sender, String input) { setDate(sender, input); }
    private boolean setDate(CommandSender sender, String input) {
        if (!admin(sender) || off(sender, on(WinterSwitches.Feature.DATE_TOOLS))) return false;
        LocalDate day = parseDate(input);
        if (day == null) {
            lang.send(sender, "invalid-date", "input", input);
            return false;
        }
        try {
            state.mode(day.toString(), false);
            modeChanged(sender);
            return !failed;
        } catch (RuntimeException failure) {
            storageFailure(failure);
            lang.send(sender, "faulted");
            return false;
        }
    }
    void commandResume(CommandSender sender) {
        guarded(sender, () -> {
            if (admin(sender) && !off(sender, on(WinterSwitches.Feature.DATE_TOOLS) || hasOverride())) {
                state.mode(null, false);
                modeChanged(sender);
                if (season.phase().equals("OFF")) {
                    LocalDate today = date(), next = sender instanceof Player ? nextWinter(today) : settings.calendar().nextStart(today);
                    lang.send(sender, "resume-off-season", "date", next, "days", java.time.temporal.ChronoUnit.DAYS.between(today, next));
                }
            }
        });
    }
    void confirmAdmin(CommandSender sender, String description, Runnable apply) {
        if (!admin(sender)) return;
        if (sender instanceof Player player) {
            core.dialogs().confirm(owner, player, lang.plain(player, "admin-confirm"), description,
                    () -> { if (isEnabled() && player.isOnline() && admin(player)) guarded(player, apply); },
                    () -> {}, p -> p.isOnline() && p.hasPermission("winter.admin"));
        } else {
            guarded(sender, apply);
        }
    }

    String thawWorlds() { return String.join(", ", new TreeSet<>(settings.worlds())); }

    void commandThaw(CommandSender sender) {
        String worlds = thawWorlds();
        confirmAdmin(sender, lang.plain(sender, "admin-thaw-confirm", "worlds", worlds), () -> {
            if (worlds.equals(thawWorlds())) applyThaw(sender);
            else commandThaw(sender);
        });
    }

    void applyThaw(CommandSender sender) {
        guarded(sender, () -> {
            if (admin(sender)) {
                state.mode(null, true);
                modeChanged(sender);
                lang.send(sender, "thaw-hint");
            }
        });
    }
    void commandReload(CommandSender sender) {
        guarded(sender, () -> {
            if (!admin(sender)) return;
            reloadConfig();
            var proposedConfig = hubMode == null ? getConfig() : hubMode.apply(getConfig());
            var proposedSnowfall = at.vystorm.winter.world.Snowfall.Settings.read(proposedConfig);
            WinterSettings proposed = WinterSettings.read(proposedConfig);
            ColdModel.Settings proposedCold = ColdModel.Settings.read(proposedConfig);
            WarmthReserve.Settings proposedReserve = WarmthReserve.Settings.read(proposedConfig);
            AdventCalendar.Settings proposedCalendar = AdventCalendar.Settings.read(proposedConfig);
            var proposedDeepFreeze = at.vystorm.winter.world.DeepFreeze.Settings.read(proposedConfig);
            SnowballDuels.Settings proposedSnowball = SnowballDuels.Settings.read(proposedConfig);
            var proposedMissions = missions == null ? null : CommunityMissions.Settings.read(proposedConfig);
            WinterSwitches proposedSwitches = WinterSwitches.read(proposedConfig);
            if (snowball != null) snowball.save();
            if (failed) {
                lang.send(sender, "faulted");
                return;
            }
            generation++;
            if (weather != null) weather.close();
            tasks.cancel();
            if (coldLoop != null && (!proposedCold.equals(cold) || !proposedReserve.equals(reserve))) coldLoop.close();
            if (missions != null) missions.configure(proposedMissions);
            if (snowfall != null) snowfall.configure(proposedSnowfall);
            runtimeConfig = proposedConfig;
            reserve = proposedReserve;
            settings = proposed;
            cold = proposedCold;
            calendarSettings = proposedCalendar;
            snowballSettings = proposedSnowball;
            deepFreeze = proposedDeepFreeze;
            if (frostbites != null) frostbites.close();
            WinterSwitches previousSwitches = switches;
            switches = proposedSwitches;
            if (previousSwitches.on(WinterSwitches.Feature.TUTORIAL) != switches.on(WinterSwitches.Feature.TUTORIAL)) {
                try {
                    if (switches.on(WinterSwitches.Feature.TUTORIAL)) core.registerTutorial(owner);
                    else core.gui().unregisterMenu(owner, "tutorial");
                } catch (RuntimeException | LinkageError unavailable) {
                    getLogger().warning("Could not update the Winter tutorial entry: " + unavailable);
                }
            }
            switchesReloaded(core == null ? null : core.command(), previousSwitches, proposedSwitches);
            if (snowball != null && !duelsOn()) snowball.disableDuels();
            if (rankingsReady) applyRankings();   // rankings.enabled, snowball fights and duels apply without a restart
            configureZones();
            syncBlizzardRegions();
            refresh();
            if (events != null) events.tick();
            startTasks();
            lang.send(sender, "reloaded");
        });
    }
    /** Strict ISO date (YYYY-MM-DD); null when the text is not a real calendar date. */
    static LocalDate parseDate(String text) {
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
    private void modeChanged(CommandSender sender) {
        if (snowball != null) snowball.disableDuels();
        generation++;
        if (coldLoop != null) coldLoop.close();
        refresh();
        if (weather != null) weather.close();
        if (events != null) events.tick();
        lang.send(sender, "changed");
    }
    String claim(CommandSender sender) {
        String feedback = claimOutcome(sender);
        lang.send(sender, feedback);
        return feedback;
    }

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

    private boolean creditHoliday(Player player, boolean visit) {
        LocalDate real = LocalDate.now(settings.zone());
        var realSeason = settings.calendar().at(real);
        String holiday = holidayFor(real, realSeason);
        if (holiday.equals("NONE") || (visit && holiday.equals("NEW_YEAR"))) return false;
        String key = HolidayRules.giftId(real, holiday, realSeason.adventWeek(), settings.christmasStart(), settings.christmasEnd());
        return gifts.credit(player.getUniqueId(), key, new ItemStack(settings.reward(), settings.rewardAmount()));
    }

    private String claimOutcome(CommandSender sender) {
        if (!(sender instanceof Player player) || !sender.hasPermission("winter.claim")) return "player-only";
        if (failed) return "faulted";
        try {
            if (missions != null) missions.credit(player);
            // Holiday gifts follow the real date in every world: a fixed admin date only changes the look of the winter.
            creditHoliday(player, false);
            return switch (gifts.claim(player)) {
                case DELIVERED -> "gift";
                case EMPTY -> "no-gift";
                case FULL -> "full";
                case BUSY -> "gift-busy";
                case RECOVERY_REQUIRED -> "gift-recovery";
            };
        } catch (RuntimeException failure) {
            storageFailure(failure);
            return "faulted";
        }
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
