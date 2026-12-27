## 1.38.0 — 2026-12-27

- New languages: Spanish, Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.

## 1.37.1 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.37.0 — 2026-12-20

- Menus look cleaner. `/winter`: cold, stored warmth and equipment protection are three short rows instead of one long line; the subtitle and the heading that repeated the Missions tab are gone; the Activities tab no longer repeats the Warmth and Missions buttons when the menu already shows them.
- `/winter admin`: Real calendar, Winter now and Next season sit side by side, the typed date below them, Thaw everything last. The snow speed and snowfall explanations moved into the fields' tooltips, the tab is now called "Snow", and Season spots appear only once (in Places when that tab is there). Shorter labels: "Phase" instead of "Winter phase", "Real calendar" and "Mark lamp" (with a tooltip that says what it does), so nothing is cut off in any language.

## 1.36.1 — 2026-12-17

- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Commands, permissions, configs and saved data stay exactly the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.36.0 — 2026-12-16

- Runs on Folia: weather, storms, cold, snowfall, northern lights, blizzard zones, the advent calendar, community missions, snowball duels, sledding and all menus work on the thread of each player. Not on Folia (one console line each says so): snow, ice and frost on the ground, winter lamps and snow-free building areas, because they change blocks all over the world from one timer; Frostbites (Minecraft 26.4) stay off there too. Paper, Purpur and Spigot keep every feature as before.
- Requires Vystorm Core 0.88.0 or newer.
- Northern lights: on some clear winter nights (`aurora.chance`, default 0.2, the same nights for everyone in a world) a green to violet curtain of light waves over the northern sky. Particles only, for players under the open sky; switch `aurora.enabled`.
- Winter crops: wheat, carrots, potatoes, beetroots, melons, pumpkins, berries, cane, cactus, bamboo and cocoa under the open sky grow slower in winter (`crops.growth-at-peak`, default 0.5 = half as fast at the peak; a milder winter slows less). Under any roof (glass too) and in the thaw they grow as usual; bone meal is not touched. Switch `crops.enabled`, also in the setup wizard as "Winter crops".

## 1.35.2 — 2026-12-12

- Minecraft 1.20.6 only: the chest menus work again. Clicks in `/winter`, `/winter admin`, the season, sled run and winter spot menus did nothing, and in the advent calendar the buttons for back, close, open all doors and gifts did nothing. No items could be taken out of these menus.

## 1.35.1 — 2026-12-12

- Fixed: the Winter player menu (`/winter` with Vystorm Core screens) failed to open while community missions were on, because the shipped missions have names with spaces such as "Snowball festival". The missions tab now opens and shows each mission by its name in the player's language.

## 1.35.0 — 2026-12-10

- Everything is on by default again (with Vystorm Core 0.85.0 or newer): a new install starts with all features on, exactly as shipped, and there is no "click to set it up" line any more. Switch off what you do not want in `/vadmin features WinterIsComing` or in the setup wizard (`/vadmin setup WinterIsComing`), which is now optional. Noisy chat messages are off by default. A server that installed this plugin with Core 0.84.0 and never changed it gets its features switched on once when Core 0.85.0 starts; anything you chose yourself stays as it is.
- Visible snowfall (`snowfall.enabled`, the white flakes around every player) is on by default on new installs. Servers that already have `snowfall.enabled` in their config.yml keep their value, and a missing key now counts as on. Players can still hide their own flakes with `/winter snowfall`. Seasons stay off by default.
- The advent calendar's chat hint on join (`advent-calendar.join-reminder`) is off on new installs (existing servers keep their setting). The New Year countdown stays on: it runs on the action bar, not in chat.
- Christmas lamps: every lamp can now have its own colours. New setting `lamps.color-mode`: `per-lamp` gives each lamp its own start colour, speed and direction, fixed by its position (so nothing flickers or changes after a restart, and lamps side by side no longer run in step); `per-chunk` lets all lamps in one chunk show the same colour while every chunk has its own; `sync` is the old look, where all lamps follow one clock. New installs use `per-lamp`. A server that already has a `config.yml` gets `sync` written for it, so existing lamps look exactly as before until you change it.
- New setting `lamps.palette`: the glass colours the lamps cycle through (default: red, lime, yellow, light blue, orange). Add more colours to make it less likely that two lamps show the same colour at the same moment. A list that is empty or wrong falls back to the default five.
- README: new sections for the Minecraft 26.4 Deep Freeze content of 1.34.0 (what it does and how to switch it on) and for the lamp colours.

## 1.34.0 — 2026-12-09

Minecraft 26.4 "Deep Freeze" content. Everything below only works on a 26.4 (or newer) server; on 26.3, 26.2 and 1.20.6 the plugin behaves exactly as 1.33.0. Each part has its own switch, and on servers that already run Winter the new switches start off: turn them on in `/vadmin features` or `/vadmin setup WinterIsComing`.

- Frostbites: a zombie that stays outside under the open sky in deep winter or in a blizzard zone turns into the vanilla frostbite after a while, like a zombie in powder snow. Leather armour keeps it a zombie. Set how many turn, how long it takes and how many frostbites may be close together under `frostbites` (`frostbites.enabled`).
- Freezing: where the plugin freezes players for damage (`cold.damage`, or a blizzard zone with damage), fully frozen players now get the vanilla Freezing effect: they shiver, then take damage over time and walk slower. A fire or campfire nearby, a roof or full leather ends it, as they end the cold (`cold.freezing-effect.enabled`).
- Brittle ice: ponds and lakes freeze to brittle ice first and harden to ice later, so the outer edge of the frozen area stays brittle (`frost.brittle-ice.edge-blocks`, default 3 blocks). Brittle ice cracks under players and mobs like in vanilla and breaks into the water below. The thaw goes back the same way: ice, brittle ice, water. Protected regions stay ice-free as before (`frost.brittle-ice.enabled`).
- Icicles: icicles hang from roof edges where wind-blown snow lies below them. They grow longer in deep winter, never form inside closed rooms or next to a light, always leave room to walk under them, drip during the thaw and melt away. Breaking them or the roof gives no items (`snow.icicles`, needs `snow.wind-blown.enabled`).
- Advent calendar: doors 8, 11, 17 and 20 now hold snow bricks, ice crystals, packed ice bricks and the music disc "Flurry". Change the doors under `advent-calendar.deep-freeze.doors`; on older servers these doors keep their old gifts (`advent-calendar.deep-freeze.enabled`).
- No chat messages: frostbites, brittle ice and icicles show themselves in the world with vanilla sounds.

## 1.33.0 — not released on its own, included in 1.34.0

- New installs start with all gameplay features off. They switch on when you run the setup wizard: Vystorm Core shows admins a "Click to set it up" line when they join, or type `/vadmin setup WinterIsComing` (from the console `/vadmin setup WinterIsComing all`). Existing servers keep their current settings.
- Needs Vystorm Core 0.84.0 or newer.
- Fixed: on a server with a single overworld the setup was not shown and its gameplay features could not be switched on (the world question had only one answer). With one overworld that is already in `worlds` the setup no longer asks for the world.

## 1.32.1 — 2026-12-07

- Requires Vystorm Core again (the no-Core Lite mode was removed).
- Storms, finished community missions and New Year no longer write chat lines. They show in the world (wind, snow and darkness for storms, fireworks for New Year) with a sound and a short action bar line. Set `event-chat.enabled: true` to get the old chat lines back.

## 1.32.0 — 2026-12-06

- Every world and every season spot can have its own season: always spring, summer, autumn or winter, its own cycle (real year, monthly, weekly or a number of days per season), a calendar that runs ahead or behind, and its own switches for snow, snow depth, year-round plants, cold and cold strength. Anything a place does not set comes from the world, then from the global settings, so existing servers change nothing. Set it in `/winter admin` > World seasons, in the spot list (click a spot), with `/winter season world|spot NAME KEY VALUE`, or under `seasons.worlds` in `config.yml`. `/winter season` shows the season where you stand and where it comes from.
- Permanent blizzard zones: `/winter blizzard add NAME [RADIUS]` makes a circle where it is always deep winter with a blizzard of its own strength. Set snow density, wind (pushes players outside), poor sight, freeze damage, snow build-up and the wind sound in `/winter admin` > Blizzard zones, with `/winter blizzard set`, or pick a preset (light, strong, extreme). Admins see the zone's edge as particles. The zones are also Core regions (kind `winter-blizzard`). Turn them off with `blizzard-zones.enabled`.

## 1.31.1

- Simulated winters no longer replace live snowball scores. Duel invitations can be declined or muted. Expired buttons stay expired, and both players need room for their snowballs before a duel starts.
- Sled races start when a rider crosses the start line. Riders keep their personal best even outside the top ten.
- Advent players can open ready doors together. Holiday gifts are credited on eligible visits, and calendar reminders can be dismissed for the season.
- Storm forecasts survive restarts. Storm notices follow season spots, shelter and heat, and the personal snowfall switch also reduces blizzard visuals. Admins can name a storm world or pause seasonal weather control.
- Setup offers loaded overworlds and shows the timezone. Reload validates the settings before applying them. Changing snow speed preserves the configured period and scan budget.
- Seasonal plants retain ownership markers. Natural snow and ice can form outside winter-managed terrain. Namespaced biome exclusions also apply to terrain and cold.
- The New Year countdown uses the action bar. Admins can mark groups of lamps, and missing lamps are removed when their chunk loads.
- Lobby servers can now run snow, holidays and the Advent calendar with a lighter snow budget. Optional activities skip their listeners and timers.
- Turn on Hub mode in `/vadmin features` or `config.yml`, add any extras to `hub-mode.keep`, and restart. Check the result with `/winter status`. Existing servers keep their current behaviour until they opt in.

## 1.31.0 (2026-12-03)

- `/winter thaw` now restores each tracked snow block in one edit, including when a restart resumes a thaw from a migrated journal. Stacked snow still clears from the top down.
- Open the Winter menu with /vwinter or from the Core Hub. Check the storm forecast, visit the Advent calendar, view scores, or surrender an active duel. The calendar stays open when collecting gifts.
- Browse sled runs and best times by page. Admins can set starts and finishes from the list, manage season spots by world and radius, and adjust snowfall in the chest menu.
- In-game admins confirm before thawing worlds, deleting sled runs, resetting saved times, or replacing or removing season spots. The server console, RCON and command blocks run these commands immediately.
- Gift commands and duel suggestions respect player eligibility. Disabling date tools also hides the admin date controls.

- WinterIsComing now starts even when Vystorm Core is missing or older than 0.65.0. In Lite mode, a single layer of snow gradually covers exposed ground in the overworld named `world` and melts again in spring. Operators see a notice when they join.
- Install a supported Core version for the usual winter settings, commands, menus, weather effects and holiday activities.

## 1.30.0 — 2026-12-02

- The snow and ice work now goes where something is left to do. A loaded chunk where a full round over its columns changed nothing counts as done and costs nothing until the snow strength or the day changes, a setting or switch changes, a season spot or snow-free building area comes or goes there, or a block in or next to it changes (players, explosions, pistons, fire, water and lava, growing plants and trees, bulk edits, chunks loading next to it). On a quiet server the snow then takes almost no tick time.
- New setting `performance.max-millis-per-tick` (default 1.0): the time the snow and ice work may take per server tick. Chunks that still need work get that time, nearest to players first, so a jump in the calendar, a server start in mid-season or newly explored land catches up in seconds to minutes instead of hours. The coastal frost keeps its reserved share (a quarter of the time and of the changes), shore searches keep their own limit, wind-blown snow keeps its own small budget and snow-free building keeps `build-mode.clear-per-tick`.
- `performance.columns-per-cycle` and `performance.changes-per-cycle` stay as upper bounds. The shipped values (96 and 16 per 20 ticks) set no bound while the time budget is on; other values still do. `max-millis-per-tick: 0` switches the time budget and the done chunks off: the fixed counts work exactly as in 1.29.
- `/winter status` shows how far the terrain is ("Terrain: X of Y loaded chunks settled", and about how many seconds are left while work remains) and what the work of the last second cost. Texts in all seven languages.
- Changes no event reports (`/fill`, `/setblock`, other plugins writing blocks directly, a changed region flag) are picked up at the latest the next day, when every loaded chunk is looked at once more.
- Tracked snow under roofs is checked in rotation even in done chunks, so closing a porch with `/fill` lets its snow melt before the next daily pass. Wind checks that run out of rays or time resume next tick, so quiet chunks can finish settling.
- The new setting is added to an existing `config.yml` with its comment, after a backup of the old file.

## 1.29.1 (2026-12-01)

- Fix: the Advent, Christmas and New Year gifts (`/winter claim`) and the Advent calendar now always follow the real date. A date set by an admin (`/winter setdate`, admin menu) only changes how the winter looks. Before, a set date stopped all holiday gifts for every player, and admins only saw a test calendar that gave nothing.
- The holiday gifts and the Advent calendar no longer depend on the winter worlds or season spots: players can claim gifts and open doors in any world.

## 1.29.0 (2026-11-29)

- With Vystorm Core 0.74.0 or newer and Vystorm Protect, the **Plugins** section of the area menu lets you switch off player cold, winter storms, sledding, snowball fights, automatic building halos and winter lamps individually. Without that combination, winter features work as before.

## 1.28.0 — 2026-11-27

- New: the Winter menu for players. `/winter` without anything after it now opens it for players instead of printing the status lines. It shows the season phase, the snow strength and the date, the player's own cold, stored warmth and equipment protection, a switch for the falling snow around them, the community missions with their progress, a Claim button for gifts and mission rewards and a Snowball duel button. Until now these were only the commands `/winter warmth`, `/winter snowfall`, `/winter missions`, `/winter claim` and `/winter duel <player>`.
- The Snowball duel button opens Vystorm Core's player picker with Vystorm Core 0.71.0 or newer: online and nearby players, and players who cannot take part in a snowball fight right now are greyed out. With an older Core the menu asks for the player's name instead.
- The menu is also listed in `/vmenu` under World. It is a Vystorm Screen where one can be shown and a chest menu on Spigot, Paper 1.20.6 and wherever screens are off. Each part follows its permission and switch as the command does (`winter.snowfall`, `winter.missions`, `winter.claim`, `winter.snowball`); parts of switched-off features are left out.
- Every command stays and works as before. `/winter status` still prints the status lines, and the console still gets them for `/winter`. Admins keep `/winter admin`. Texts in all seven languages.
- New: snow-free building. Players switch it on in the Winter menu ("Snow-free", one click) or with `/winter build`. The plugin's snow and ice within 24 blocks of the spot where they switched it on go back to the original blocks within a few seconds, nearest first, exactly as the thaw would restore them (plants under the snow included). The spot stays free of the plugin's snow and ice while the switch is on and for 30 minutes after the player switches it off or logs out; then the snow comes back with the normal passes, gently. The menu shows the state ("On", or "snow-free for 12 more min") and the action bar says when the clearing starts, when it is done and when the area ends. Before, build mode only followed the player, cleared at the slow pace of the normal passes, let the snow come back as soon as he walked away and was only a command.
- Snow-free building only clears where the player may build: Vystorm Core's build check (Core 0.69.0 or newer, the same answer bulk edits get from regions, claims and Protect) leaves other players' protected plots as they are; with an older Core, regions with the flag `build` set to false. One area per player, at most 16 areas on the server at the same time (`winter.build.unlimited` is not counted), 10 seconds between two moves. New settings under `build-mode`: `max-radius`, `after-minutes`, `max-areas`, `cooldown-seconds`, `clear-per-tick` (64 blocks per tick on top of the normal passes). `build-mode.radius` keeps its value. The admin panel has a Building tab with the areas in use and the way to a permanent snow-free place (a season spot or a region with the flag `winter` set to false).
- New opt-in switch `build-mode.halo.enabled`, off by default: when you switch it on, a block a player places, or breaks near the surface, keeps a circle of 6 blocks around it free of the plugin's snow and ice for 30 minutes (`build-mode.halo.radius`, `build-mode.halo.minutes`), without any click. Snow next to a new block then disappears, so it stays off unless you want it; snow-free building through the player's own switch above is the normal way. Blocks under the ground do not count. Shovelling the plugin's snow works as before: that spot stays clear.
- Fixed (`build-mode.under-blocks.enabled`, on): a block placed on the plugin's snow (or ice) floated one block or more above the ground after the thaw, because the snow under it melted. That snow now stays under the block and belongs to the world. Snow under blocks placed before this version is left to the thaw as before, and a snow-free area does not take it away either, so nothing drops now.
- Snow-free areas and halos keep only the plugin's snow and ice away: the cold, storms, falling snow and missions are unchanged, it is still winter there. They are kept in memory: after a restart the snow comes back gently. Both new switches are added to an existing `config.yml` with their comments, after a backup of the old file. Texts in all seven languages.
- Fixed: riding a boat no longer overloads the server. The sledding code asked itself for its options on every move of a boat with a rider and ended in a stack overflow each time; the bug came with 1.27.0.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.27.0 — 2026-11-24

- Servers in winter will see the open snow change during the next passes after the update. Each biome now has its own depth: snowy peaks, slopes and groves get the full `snow.max-layers`, taiga about 85 percent, plains and forests about 70 percent, rivers and swamps about half, beaches 40 percent, and jungles and savannas only a patchy dusting. Across a biome border the depth changes gently over about 20 blocks. Snow in front of a step builds a ramp, the top edge of a step is rounded a little, an even slope keeps the same depth, and the snow next to a roof edge or a tree crown thins out to 6 layers at the roof line, so the step down to the snow under the roof is at most a few layers. The patches of different depth are larger and much flatter than before, and the first snow of the season lies in small patches. To keep the look of 1.26.0, set `snow.cover: classic` in `config.yml` and run `/winter reload`.
- New settings `snow.cover` (`smooth` or `classic`) and `snow.biome-depth` (the depth per biome as a share of `snow.max-layers`, from 0 to 1). Biome names are written without `minecraft:`, patterns with `*` such as `"*_taiga"` work too, and every vanilla Overworld biome from 1.20.6 to 26.x has a value, the pale garden included. Biomes from other plugins and data packs get a depth from their temperature. Both keys are added to an existing `config.yml` on the first start, with their comments, after a backup of the old file. `snow.excluded-biomes`, `snow.drift-strength`, `snow.ramps` and `snow.transition-blocks` keep working as before.
- Wind-blown snow under roofs uses the new depth of the open ground around it. In a full winter at the default settings this means up to 4 layers under a roof edge, as before.
- `/winter status` shows which snow cover is in use.
- The thaw brings back every original block as before. The plugin still never loads a chunk: a neighbour in a chunk that is not loaded counts as level ground until it is loaded. Over the study areas the new cover places about 17 percent fewer snow layers in a full winter than 1.26.0.
- Large edits of edit tools built on Vystorm Core 0.69.0, such as `/vedit` of VystormBuild, write blocks without the usual block events. The plugin now follows them chunk by chunk: a block that such an edit writes over the plugin's snow or ice stays when the snow melts, and when the edit is undone, the snow that comes back melts in the thaw as before. For that undo the plugin remembers the replaced snow of up to 100,000 positions per world until the server restarts; snow that an undo brings back after a restart stays. With an older Core nothing changes.
- On a server that had been running for a while, the last snow of a thaw could stay for a very long time, for example the snow on top of blocks a player had put where the plugin's snow was. It went away only after a restart. The terrain pass now finds every position that is still to melt within one round of its chunk, and chunks with nothing to melt or to snow on no longer take a share of the work. The same goes for the coastal ice: when the winter fades and a lake's ice is now too far from the shore, it melts within a few rounds of its chunk instead of a cell at a time. Where and how fast water freezes is unchanged.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.26.0 — 2026-11-22

- Two new rankings of the current winter season: `winter:snowball-hits`, the players with the most snowball hits on other players, and `winter:snowball-wins`, the players with the most snowball duels won. Vystorm Boards shows them on a board with `{type: top, source: "winter:snowball-hits", rows: 10}`, and the same values are placeholders, for example `%vystorm_winter_top_snowball-hits_1_name%` and `%vystorm_winter_rank_snowball-wins%`. They are read from the snowball leaderboard that `snowball.json` already holds, so players who are offline are listed from the first start, and a new season starts them empty like the leaderboard. Only names and numbers are shown.
- Showing the rankings on a board needs Vystorm Core 0.67.0 or newer and Vystorm Boards 1.21.0 or newer. The plugin itself still runs with Vystorm Core 0.65.0 or newer; with an older Core it offers no rankings and everything else works as before.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` as "Rankings" in seven languages. It is added to an existing `config.yml` on the first start, with its comment. Off, or with `snowball-fight.enabled` off, the rankings are not offered; with `snowball-fight.duels.enabled` off only `winter:snowball-wins` is gone. A change applies with `/winter reload` without a restart.
- The file format of `snowball.json` is unchanged.

## 1.25.0 — 2026-11-21

- Servers that are already in winter will see snow appear under roof edges, porches, bridges and tree canopies that are open to the wind during the next passes after the update. If you do not want that, set `snow.wind-blown.enabled: false` in `config.yml` and run `/winter reload`, or switch off "Wind-blown snow" in `/vadmin features`. Snow on open ground is the same as before.
- New: wind-blown snow. The snow comes in at 20° with a wind from the west, so it also lies under roofs and canopies on the windward side. The snow is deepest at the windward edge and thins out towards the inside like a drift, not like stairs: each row along the edge has its own drift line, so the snow reaches 2 to 3 blocks under a roof 3 blocks high, 2 to 4 under 5 blocks and 3 to 5 under 8 blocks, in soft waves along the edge. The pattern is fixed per place and the same after every restart. Under an opening only two blocks high (a low porch, a doorway) there are never more than 2 layers, so players can still walk in. The README has the full table.
- Never inside closed rooms. Each path of the snow is followed block by block, and any block that touches it, also at a corner or an edge, stops it. Walls, glass, panes, fences, slabs, stairs, doors and trapdoors (open or closed) and leaves keep it out, so a house with a door and windows stays free of snow from every wind direction.
- When a player places a block that closes a porch or another sheltered spot, the snow there is checked again within seconds and melts if the wind no longer reaches it. Spaces closed by commands or other plugins are checked at the plugin's next pass over the chunk.
- New settings under `snow.wind-blown`: `enabled`, `angle` (0..40), `wind-from` (west, north, east, south or a compass degree), `max-height` (2..24), `max-layers` (1..8, default 4) and `leaves-block`. They are added to an existing `config.yml` on the first start, with their comments, after a backup of the old file.
- `/winter status` shows a line for wind-blown snow with the wind direction, the angle and the number of paths traced since the start.
- Falling flakes (weather, client snow, particles) still fall straight down. The thaw brings back every original block, the ones under roofs included. The work for wind-blown snow stays inside the existing terrain pass with a small budget of its own per tick and never loads a chunk.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.24.3 — 2026-11-20

- `/vadmin features` shows every Winter switch with a readable name in the admin's language, such as "Spring thaw" or "Snowball duels", together with its one-line description. Before, the screen built most names from the config keys.
- `/winter duel`, `/winter surrender` and `/winter sled` now say which switch they need. With `snowball-fight.enabled` or `sledding.enabled` off they answer "This needs “Snowball fights” (snowball-fight.enabled), which is switched off on this server." These commands stay in tab completion as long as their own switch is on.
- The date buttons and the lamp button of the admin menu name `date-tools.enabled` or `lamps.enabled` in the same way when that switch is off. Config keys and defaults are unchanged.

## 1.24.2 — 2026-11-19

- Snow near the coast keeps up with the calendar. Coastal frost now has its own budget: the search for the nearest shore no longer ends the snow pass of that tick, so worlds with sea or lakes in the loaded chunks get their snow as fast as worlds without water. Before, every search for a shore stopped the pass for the rest of that tick, and near the sea the snow could lag behind the date by many minutes.
- The shore search only looks as far as the frost reaches on that day. At low frost this is a few blocks instead of the whole `frost.ocean-radius`, so the frost costs the server much less early in the season. Ice still forms and melts on exactly the same water as before.
- Frost and snow share the `performance.changes-per-cycle` budget fairly: the frost may take up to a quarter of it while the snow is still growing and everything the snow leaves unused. No new settings.
- Winter no longer stops on a normal world. The plugin remembers every block it changed so the thaw can bring the original back. Until now this list was one file for the whole server (`blocks.jsonl`) with a fixed limit of 100000 positions: the area around a single player could reach it on the way to full winter, and then the snow simply stopped without a word. The list is now kept per chunk, inside the chunk itself, and only loaded chunks are held in memory (about 22 bytes per position instead of about 900, and about 5 bytes per position on disk instead of 350 bytes for every single change).
- `performance.max-tracked-blocks` is now a safety limit far above normal use: the default is 2000000, and the limit in use grows with the loaded chunks (256 per block of `snow.max-layers` plus 512 per loaded chunk), so an existing config with 100000 no longer limits the snow. If the limit is ever reached, the console says once "Winter stopped placing snow: tracking limit N reached; raise performance.max-tracked-blocks" and `/winter status` shows the same line.
- The thaw now gives the memory back: a position whose original block is back leaves the list, so "Tracked positions" in `/winter status` goes down while the snow melts and reaches 0 after a full thaw. Each position stores only its original block and the plugin's current block, no longer every snow layer it ever had.
- The old `blocks.jsonl` is read on the first start and its positions move into their chunks when those chunks load. A copy of the old file is kept as `blocks.jsonl.bak-1.24.1`. A chunk's positions leave the old file only after the chunk was saved with its new list and read back after a restart; the rest of the old file is rewritten in a compact form through a new file that replaces it in one step, so a crash at any moment loses no original block. `/winter status` shows how many old positions still wait for their chunk.
- Because the list is saved together with the chunk's blocks, a crash or a world rollback always returns both to the same moment. Natural snow and ice are never taken over or removed, and blocks that players broke or replaced stay theirs, as before.
- **Warning before going back to an older version:** run `/winter thaw` with 1.24.2 first and wait until "Tracked positions" in `/winter status` is 0. Older versions do not know the new per-chunk storage: 1.24.1 refuses to start with the new `performance.max-tracked-blocks` value, and an older version would leave the snow of 1.24.2 in the world because it cannot find the original blocks.

## 1.24.1 — 2026-11-19

- Early winter looks like early winter. The first snow now appears in patches that fill in over the first third of the season. The first layers now appear scattered over open ground, also on grass, ferns and flowers, which are covered with one layer as soon as their column gets snow. Before, small plants were only covered from four layers on and then at once with four layers, so at low frost the meadows stayed bare while the ground in front of every step and the roofs turned white in thick lines.
- Snow ramps in front of a step and on stepped roofs grow with the snow around them: the extra layers are at most as many as the snow already lying in that place, so there is no ramp on bare ground. At full winter ramps are as before.
- The terrain pass looks at the columns of a chunk in a shuffled order instead of row by row, so snow that is still growing lies scattered instead of in straight lines.
- With season spots (`season-spots.only-inside: true` and at least one spot in the world), all visible winter now stays inside the spots: the falling snow and the snowy biome colours, storms and the cold. The world outside keeps its own weather and colours. Before, only the snow and ice on the ground respected the spots.
- Snow that an older version laid too deep for the current date shrinks to the new depth during the normal passes; covered plants come back from the journal when their column has no snow yet.

## 1.24.0 — 2026-11-18

- Requires Vystorm Core 0.65.0. Update Core before you update this plugin.
- Every feature can now be switched on and off. All switches are listed in `/vadmin features` with a one-line description in all seven languages, and a change applies at once (only `tutorial.enabled` needs a restart). On the first start the new switches are written into your existing `config.yml`, with their comments; a backup of the old file is made first. A missing switch counts as on, so nothing changes until you switch something off.
- New switches for the snow: `snow.enabled` (master switch: off means no new snow or ice, and what lies stays until `/winter thaw`), `snow.spring-thaw.enabled` (off: the snow stays after the season until `/winter thaw` or the next winter), `snow.drifts.enabled`, `snow.soft-edges.enabled`, `season-spots.enabled`.
- New switches for holidays and cold: `holidays.enabled` (master for gifts, countdown and fireworks), `holidays.countdown.enabled`, `cold.hot-meals.enabled`, `cold.warm-hands.enabled`.
- New switches for the games: `snowball-fight.duels.enabled`, `snowball-fight.hit-chill.enabled`, `sledding.runs.enabled`.
- New switches for administration: `admin-menu.enabled`, `date-tools.enabled` (`/winter preview`, `setdate`, `resume`), `world-events.enabled` (winter events for Core's event catalogue), `tutorial.enabled`.
- Older keys keep their names and now also show in `/vadmin features`: `snow.cover-leaves`, `snow.cover-small-plants`, `snow.remove-tall-plants`, `snow.ramps`, `snow.cover-stairs-and-slabs`, `protection.protect-core-regions`, `weather.packet-snow`, `weather.warm-biome-particles`, `holidays.advent`, `holidays.christmas`, `holidays.new-year`, `holidays.fireworks`, `cold.damage`, `cold.breath`, `cold.warnings`, `advent-calendar.catch-up`, `advent-calendar.join-reminder`, `storms.darkness`. `season-spots.only-inside` is still read.
- A command of a switched-off feature answers "This feature is switched off on this server." It is also gone from tab completion and help while the switch is off. The player menu entry for duels and the admin panel disappear while their switch is off. Scores, sled times, spots, calendar doors and gifts in the pouch are kept.
- Placeholders: the plugin registers the namespace `winter` with 15 values (season phase and strength, holiday, date, days to the next milestone, cold and warmth of a player, snowball scores, Advent doors). Examples: `%vystorm_winter_phase%` and `{winter:cold}`. They work in Vystorm texts and, through PlaceholderAPI, in other plugins. A value of a switched-off feature is empty.
- Tab completion and help follow a switch at once, without registering the command again.
- Fix: `sledding.enabled: false` now also stops the timed sled runs; before, the clock kept running.

## 1.23.0 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- The order in which Vystorm plugins react to the same event is now set in one place, Vystorm Core (`event-order` in Core's `config.yml`). The protection of the snow and ice that winter placed (melting, liquids, mobs, explosions and pistons) now denies before other plugins act.
- Lighter on the server: the settings `snow.ramps`, `snow.cover-stairs-and-slabs` and `snow.remove-tall-plants` are read once with the other settings instead of for every block. Behaviour is unchanged.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.22.1 — 2026-11-17

- Visible snowfall is easier to see: the default is now 200 flakes per second at flake size 1.5 (it was 60 at size 1.0, which was hardly visible), and the flakes stay close around the player instead of spreading far beyond the set radius. Servers that already set `snowfall.amount` or `snowfall.flake-size` keep their values.

## 1.22.0 — 2026-11-17

- **Visible snowfall:** white dust particles fall around every player, whatever the weather and the biome, and only that player sees them. It is off by default; switch it on with `snowfall.enabled: true` in `config.yml` and run `/winter reload` (it is also a switch in the Core config editor). Settings: `amount` (flakes per player per second, 1–400, default 60), `radius` (4–24 blocks) and `height` (3–16 blocks) of the snow box around the player, `flake-size` (0.5–2.0), `only-under-sky` (no flakes under a roof, default on) and `only-in-winter` (only while the plugin's winter is active in that world, default on). When season spots limit the snow, flakes only fall inside the spots.
- Players can switch the falling snow off or on for themselves with `/winter snowfall` (permission `winter.snowfall`, default true; the choice is remembered). `/winter status` shows whether snowfall is on, and the winter admin panel has a "Snowfall amount" slider (0 = off, up to 400).
- The "snow speed" slider only sets how fast snow grows on the ground; it does not change the falling snow. In all seven languages.

## 1.21.0 — 2026-11-16

- `/winter status` now tells admins when season spots limit the snow ("snow only falls inside N spots"), so a missing snowfall elsewhere is easy to explain. In all seven languages.

## 1.20.1 — 2026-11-15

- Season spots only limit the world they are in; other worlds keep snow everywhere.
- Snow outside the spots and around builders melts quickly instead of over hours: those chunks are checked first, and the snow is removed in one step instead of layer by layer. In build mode the plugin's ice nearby turns back into water too.

## 1.20.0 — 2026-11-15

- **Season spots:** snow can be limited to places instead of whole worlds. Admins set a circle where they stand with `/winter spot add NAME [RADIUS]` (8–2000 blocks, default 64). `/winter spot list` and `/winter spot remove NAME` manage the spots. Once one spot exists, the plugin's snow only falls inside the spots, and edges thin out softly (`season-spots.only-inside`).
- **Build mode:** `/winter build` lets players build without the plugin's snow. No new snow forms within 24 blocks of them, and the plugin's existing snow there melts away. Natural snow stays (`build-mode.radius`, permission `winter.build`).
- Rebuild the Advent calendar and winter admin menus as Core Panels, with door selection, progress, date and snow-speed controls, and thaw confirmation.
- Keep both original chest menus as fallbacks for clients or Core installations without Panels. No item-moving menus were found.

## 1.19.1 — 2026-11-14

- Performance: with seasons switched on, the season terrain pass re-read the season settings and parsed the start date for every single block. The season clock is now cached until its settings change and the season is worked out once per pass.

## 1.19.0 — 2026-11-12

- Winter weather events: now and then a winter world gets a snowstorm or a blizzard. Players are warned a few minutes before; during the storm players outside get colder faster, see dense snow and (blizzard) pulsing darkness, and the action bar tells them to find a roof or a fire. `/winter storm` shows the next or running storm; admins start one with `/winter storm snowstorm|blizzard` or end it with `/winter storm stop`. Weak early or late winter makes storms rarer. Settings under `storms`, also in the first-run setup.

## 1.18.0 — 2026-11-11

- Sledding: boats glide faster on snow and faster still downhill and on snow ramps, up to a speed cap (`sledding.*`). Admins build timed sled runs with `/winter sled create <name>` at the start and `/winter sled finish <name>` at the finish; crossing the start in a boat starts the clock, and `/winter sled top <name>` shows the ten best times.

## 1.17.0 — 2026-11-11

- Snow speed slider in /winter admin: 4 to 512 changes per second. All changes of a tick share one journal write.
- Short tutorial in the main menu (/vmenu → Tutorials) in all seven languages.
- Snow spreads faster on new installs (16 changes per second instead of 4), with a setup question for the speed.

## 1.16.0 — 2026-11-09

- Year-round seasons (optional): real year, one season per month or per week. Spring grows grass and flowers, summer tall plants, autumn berry bushes. Plants under a roof and on farmland stay as they are.
- Snow now settles on top of stairs and bottom slabs. The blocks themselves are never changed.
- Fixed snow spreading far slower than `performance.changes-per-cycle` allows: only one change per cycle was made.
- Snow forms ramps towards one-block steps instead of lying flat.
- Tall plants disappear in winter and come back on thaw.

## 1.15.0 — 2026-11-09

- New `/winter admin` menu: follow the real calendar, jump to winter, choose a date, thaw, open all settings and place lamps without remembering commands.
- Test the Advent calendar: while a date is set, admins see the calendar on that date. Their doors give nothing and do not count.
- Snow now also covers single-block flowers and other small plants, not only short grass and ferns. They come back on thaw.
- Christmas lights: `/winter lamp` turns the glass block you look at into a colour-changing light during winter. Only nearby players see the colours; the world keeps the real glass.

## 1.14.2 — 2026-11-09

- Locked Advent doors now look locked (the first door looked like an opened one) and clicking one says when it opens.
- `/winter thaw` explains how to bring winter back; `/winter resume` outside the season says why there is no snow and how to test.

## 1.14.1 — 2026-11-08

- Preserve empty or invalid saved data for recovery instead of resetting it; migrate language files atomically.
- Stop winter work consistently after reward, score or New Year storage failures, including during reload.
- Ignore snowballs from Creative, Spectator and disconnected players, and preserve duel results once time expires.
- Pause cold and snowball fights during the seasonal thaw, and respect excluded biomes in fallback snow particles.
- Ignore Advent calendar clicks after disconnect and correct gift confirmations, recovery paths and translated messages.

## 1.14.0 — 2026-11-07

- Added community winter missions. `/winter missions` shows the whole server's progress toward seasonal snowball, hot-meal and Advent-calendar goals. Real accepted snowball hits, consumed stews and newly opened Advent doors contribute in enabled winter worlds. Cancelled events, Creative/Spectator play and administrator date overrides do not contribute.
- A mission reward storage failure during claim now halts further rewards and world edits safely.
- Added all seven languages, persistent progress, permission checks and focused regression tests. Existing Spigot/CraftBukkit and Paper paths remain supported.
- See `FEATURE_VALIDATION.md` for the tested build and native server flows.

## 1.13.1 (2026-11-07)

- Register the update checker against the newly published Winter Is Coming resource (Spigot 140367).
- Correct the compatibility documentation: Core 0.51.0 or newer is required.
- No gameplay or configuration changes from the validated 1.13.0 release.

## 1.13.0 (2026-11-07)

- Route rich messages, translated material names and freeze control through Core 0.51.0's Bukkit compatibility layer.
- Keep winter cold locked between updates on CraftBukkit/Spigot while preserving explicit warming, thawing and disconnect cleanup.
- Requires Vystorm Core 0.51.0 or newer. Actual server validation is recorded in release/VALIDATION.md.

## 1.12.0 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.10.0 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x. Java 21 bytecode and api-version 1.20.6; build toolchain remains JDK 25.
- Use the stable Keyed contract for biomes across the enum/interface API transition, preserving biome exclusions and shoreline detection.
- On 1.20.6, native client biome packet snow is unavailable in Core; the existing optional snow particles provide the fallback, now with one console notice. Terrain, cold/warmth, gifts, chest calendar and duels remain available. Custom materials must exist on the running server.
- Offline compat1206 compilation and compatibility tests against both old and current APIs are part of check. No new Core compat-package dependency or minimum Core version increase.

## 1.9.0 (2026-11-02)

- New: stored warmth for winter journeys. After fully warming up at an existing heat source, players charge a temporary reserve (20 seconds to fill, 60 seconds of ambient-cold protection by default). Away from heat it drains even indoors; partial charges work and normal cold recovery continues. Snowball chill and vanilla powder snow keep their existing behaviour.
- Configure with `cold.reserve.enabled`, `cold.reserve.charge-seconds` and `cold.reserve.duration-seconds`; older configs use the defaults. Localized full/empty hints respect `cold.warnings`, and `/winter status` shows remaining seconds. No new permissions. Reserves clear on logout, ineligibility, reload, date/mode changes and shutdown.

## 1.8.0 (2026-11-02)

- New: give up a running snowball duel with `/winter surrender` (`/winter aufgeben`, `/winter 认输`) without disconnecting. Your opponent receives one win, and both players get a localized result. Requires the existing `winter.snowball` permission; no new settings. A duel whose deadline has already passed keeps its normal timed result.

## 1.7.0 (unreleased)

- New: hand warmers. A lantern or soul lantern held in the main or off hand blocks as much winter cold as one leather armour piece (25%), so you can head out into the snow with a light instead of a full leather set. Configure the items with `cold.hand-warmers` (default `[LANTERN, SOUL_LANTERN]`; `[]` switches them off, unknown names are rejected on reload). The cold warning now mentions the lantern.

## 1.6.0 (unreleased)

Needs Vystorm Core 0.45.0.

- Simplified Chinese (zh_cn) translation.
- `/winter` now runs through Vystorm Core's command system: subcommands, help, tab completion and error messages in the player's language (`/winter kalender`, `/winter schneeball`, `/winter 决斗 Alex` work next to the English names for everyone), a clickable `/winter help` (`hilfe`, `帮助`), a "did you mean" for typos and an entry in `/vhelp`. New localized root commands `/winterzeit` (German) and `/凛冬将至` (Chinese) from the language files (`commands.winter.*`); which languages are active is set server-wide in Core (`commands.localized-aliases`). `/winter` and all English subcommands and arguments work as before, also from the console. Admin subcommands (`preview`, `setdate`, `resume`, `thaw`, `reload`) are hidden from players without `winter.admin`. The command is no longer declared in plugin.yml; the old `usage` and `player-command` texts are gone (Core writes usage lines and errors).

## 1.5.0 (2026-10-30)

- New: Advent calendar. `/winter calendar` (also in the Core main menu, category World, and as a clickable hint on join) opens a chest menu with 24 doors; from December 1 to 24 each door holds a small vanilla gift. Missed doors can be opened later in December (`advent-calendar.catch-up`, default true). Gifts use the Core reward pouch with one ID per door and year (never paid twice; full inventories keep them for `/winter claim`). Real date only, winter worlds only. Configure the 24 rewards under `advent-calendar.rewards`; permission `winter.calendar` (default true). Opened doors are stored in `calendar.json`.
- New: snowball fights. Snowball hits on other players in winter worlds count for a seasonal leaderboard (`/winter snowball`: own hits, duel wins, rank and top 5) and chill the target a little (`snowball-fight.chill`, leather reduces it). Snowball duels via `/winter duel <player>` or the Core 0.43.0 player menu (sneak + right-click a player), with a clickable [Accept]: first to 10 hits or the leader after 120 seconds wins; both players are topped up to 16 snowballs. PvP/region protection that cancels a hit also cancels the point; no item rewards. Permission `winter.snowball` (default true); scores in `snowball.json`.
- Existing configs need no changes: missing `advent-calendar` and `snowball-fight` settings use the defaults.

## 1.4.0 (2026-10-29)

- New: hot meals warm you up. Eating mushroom stew, rabbit stew, beetroot soup or suspicious stew removes half of the full winter cold at once (action bar hint "The hot meal warms you up."). Configure with `cold.warm-food` (0..1, default 0.5; 0 disables). Missing in older configs means 0.5.
- Fixed: `/winter claims` (pending gifts in your reward pouch) required `winter.admin`, so normal players could not see their own pending gifts. It now only needs `winter.claim` and is offered in tab completion for players. Admins in the console still get the reward-records hint.

## 1.3.1 (2026-10-28)

- Registers itself for the Vystorm Core update check (Core 0.40.2+); older Cores are unaffected.

## 1.3.0 (2026-10-28)

- New: cold and warmth. In a controlled winter world, survival/adventure players outside slowly get cold: vanilla frost overlay, slight slowdown and visible breath clouds. Fire, lava, magma blocks and lit campfires/furnaces within 4 blocks warm them up quickly; roofs and caves (little sky light) let them recover slowly. Each leather armour piece blocks 25% of the cold, full leather makes players immune (like powder snow). Nights, snowfall and swimming are colder; cold scales with the season strength. No damage by default (`cold.damage: false` keeps players just below fully frozen); action bar hints when getting cold and when warming up. Vanilla powder snow keeps working as before. Configure under `cold` or set `cold.enabled: false`. `/winter status` shows your current cold level.
- Fixed: all messages with values (status, preview, countdown, claims, invalid date, next season) showed raw tags like `<date>` instead of the value, because Core's language system uses `{date}`. Bundled files are fixed, and existing copies in `plugins/WinterIsComing/lang/` are updated automatically on start (backup `*.yml.bak-1.2`).
- `/winter status` now shows the next milestone during the season: peak, thaw or end, with date and days left.

## 1.2.2 (2026-10-27)

- Tab-complete dates for /winter preview and /winter setdate: today plus the start, peak, thaw and end of the current or upcoming season.
- Invalid dates (for example 2026-02-30 or 24.12.2026) now show a clear YYYY-MM-DD hint instead of a raw Java parser message.
- Outside the season, /winter status also shows when the next winter starts and how many days remain.
- The Gradle build now defaults to libs/Vystorm_Core.jar; -PvystormCoreJar still overrides it.

## 1.2.1 (2026-10-26)

- Reject extra command arguments before thaw/resume/reload or gift actions execute. Date commands require exactly one date; malformed commands show usage without changing state.

## 1.2.0

- Use Vystorm Core 0.33.0 client-only biome packets for native snowfall in warm biomes; enable with weather.packet-snow (default true).
- Preserve server/saved biomes and spawning rules; honour configured biome exclusions. Vanilla snowy-biome colours apply to the client.
- Release the view on reload, season end, world change and disable. Restore current original biome data; reapply after reconnect and newly sent chunks.
- Keep optional snow particles as a fallback when packet snow is disabled or unavailable.
- Validate native client precipitation and real screenshots on Paper and Purpur 26.2, including reconnect and restoration.

## 1.1.0

- Snow covers supported leaf canopies and stacks across blocks, with 1–64 total layers and a new-install default of 12.
- Coherent configurable snow drifts and softer transitions inside protected/excluded-biome borders.
- Optional temporary covering of short grass and ferns with journaled restoration after thaw/restart; foreign replacements are preserved.
- Snow clears and thaws from the top of each owned stack downward.
- Existing max-layers values remain unchanged; set snow.max-layers to 12 to opt into the deeper default.

# 1.0.1

- Fix coastal frost fairness across multiple loaded chunks: exhausting the shore-search budget now ends the cycle instead of advancing past unexamined water columns.
- Add a five-phase server fixture and independent snapshot checks for continuous shoreline freezing, Core protection, and exact restoration after winter.
- Add the winter-themed Vystorm V resource icon.
- Update safely by replacing the Winter JAR and restarting; keep the existing config and block journal. No data migration or reset is needed.

# 1.0.0

- Calendar-based gradual snow, coastal/inland frost and thaw with explicit world and biome controls.
- Core region protection, owned event domain, seasonal SpawnDirector modifiers and localized administration.
- Durable asynchronous block intents, compare-before-apply checks, restart recovery and bounded loaded-chunk processing.
- Advent/Christmas/New Year gifts through Core RewardPouch; real-time New Year countdown and cosmetic fireworks.
- MIT-licensed initial free release for Paper/Purpur 26.2 and Java 25; requires Vystorm Core 0.32.0+.
