# Winter Is Coming

## Lobby / hub servers

For a lobby with snow cover, falling snow, holiday gifts, the New Year countdown and fireworks, and the Advent calendar, enable Hub mode in `config.yml` or `/vadmin features`. Winter still follows your configured worlds and dates. The preset turns on falling snow in those worlds. Players can use `/winter snowfall` to hide or show their own flakes. Admin date tools remain available.

```yaml
hub-mode:
  enabled: true
  keep: []  # Use [snowball-fight] to bring back snowball fights.
```

Restart after changing either setting. The config comment lists all valid keep keys. Each entry turns on that feature and preserves its own options. Rankings need snowball fights, so keep both to show snowball rankings. Use `/winter status` to see the active preset and exceptions.

Hub mode uses 0.5 ms per tick for snow when `performance.max-millis-per-tick` has its usual value of 1.0. Other values, including 0, keep their configured meaning. Switch Hub mode off and restart to restore your usual settings.

## Area flags

With Vystorm Core 0.74.0 or newer and Vystorm Protect, the Plugins section of the area menu offers six flags.

| Flag | What it controls |
| --- | --- |
| `cold` | Player freezing and stored warmth |
| `storms` | Storm warnings, forced snowfall, darkness and extra cold |
| `sledding` | Boat boosts on snow and timed sled runs |
| `snowball-fight` | Snowball hits, chill and duel challenges |
| `build-halo` | The automatic snow-free circle around surface edits |
| `lamps` | Colour changes at winter lamp blocks |


## Wind-blown snow (1.25.0)

The snow comes in at an angle with the wind, so it also settles under roof edges, porches, bridges, overhangs and tree canopies that are open to the wind. The wind blows from one direction in every world, west unless you change it. How far the snow gets under a roof depends on the height of the roof. The snow is deepest at the windward edge and gets thinner towards the inside, so there is no hard line where it ends. It lies like a drift, not like stairs: every row along the edge has its own drift line, so in one row the snow stays deep for an extra block and in the next it thins out sooner, and these differences wander along the edge in soft waves a few blocks long. The pattern belongs to the place (the same blocks every time, also after a restart). With the default angle of 20° and `max-layers: 4`, the layers per block counted from the windward edge of a roof that is open on every side, the most common rows first:

| Free blocks under the roof | Snow reaches | Deep winter | About a quarter into the winter |
| --- | --- | --- | --- |
| 2 | 1 to 2 blocks | 2, 1 (sometimes 2) | 2, 1 (sometimes 2) |
| 3 | 2 to 3 blocks | 4, 2 / 4, 3, 1 / 4, 3, 2 | 3, 2, 1 / 3, 1 / 3, 2 |
| 5 | 2 to 4 blocks | 4, 2, 1 / 4, 3, 2, 1 / 4, 3, 1 | 3, 2, 1 / 3, 3, 2, 1 |
| 8 | 3 to 5 blocks | 4, 3, 2, 1 / 4, 4, 3, 2, 1 / 4, 2, 1 | 3, 3, 2, 1 / 3, 2, 1 / 3, 2, 2, 1 |
| 12 | 4 to 6 blocks | 4, 4, 3, 2, 1 / 4, 3, 2, 1 / 4, 3, 3, 2, 1 | 3, 2, 2, 1 / 3, 3, 2, 2, 1 |

The first block under the roof always gets the full depth; from one block to the next the snow never drops by more than 2 layers. Along the sides of a roof that face the wind at up to 45°, the snow also forms a drift from that side, so the corners are rounded. Early in the winter single blocks stay bare, as on open ground. A block that gets fewer paths of snow (for example near a post) can have less. Under a roof that is open on several sides, some snow also comes in from the sides that face the wind at up to 45°. Under an opening only two blocks high (a low porch or a doorway) there are never more than 2 layers, so a player can still walk in.

Never inside closed rooms. The plugin follows each path of the snow block by block and counts every block that touches the path, also at a corner or an edge, as a wall. Walls, glass, panes, bars, fences, slabs, stairs, doors and trapdoors (open or closed) keep the snow out, and so do leaves unless you set `leaves-block: false`. A house with a door and windows gets no snow inside, whichever way the wind blows. When a player closes a porch with blocks, its snow melts again within seconds; a space that is closed by commands or by another plugin loses its snow when the plugin's pass next visits that chunk.

```yaml
snow:
  wind-blown:
    enabled: true       # the switch "Wind-blown snow" in /vadmin features
    angle: 20           # 0..40 degrees from the vertical
    wind-from: west     # west, north, east, south or a compass degree (0 = north, 90 = east)
    max-height: 12      # 2..24: the highest roof or canopy the snow still gets under
    max-layers: 4       # 1..8 layers under a roof
    leaves-block: true  # leaves stop the snow, so under a tree it lies along the windward rim only
```

How the depth under a roof is worked out: the full depth is the depth the snow has on open ground at that moment, but at most `max-layers`, at most 7 when a block lies right above (the snow never touches it) and at most 2 under an opening two blocks high. Each row has a drift line: from the full depth at the first block it falls to nothing between the reach of a single path and two blocks further in; where exactly it ends, whether it stays deep first or falls early, and where its one-layer steps land come from fixed patterns of the position (smooth along the edge, so neighbouring rows are similar). The distance is counted straight into the wind, or along the sides at 45° when that is shorter. A block that a quarter or more of the paths reach gets the drift line's depth, at most that share of the full depth and at least one layer. Behind the last block the paths reach, snow drifts in from the block in front of it (on the windward side) if that block lies under the roof too: up to the drift line, and always at least one layer less than that block. That drift only moves from one free block to the next at the same height, never through a wall, door, pane, fence or across a corner, so closed rooms stay empty. Existing configs get these keys on the first start, with their comments (a backup of the old file is made first). `/winter status` shows whether wind-blown snow is on, the wind and how many paths were traced since the start.

What stays as it was: open ground keeps the same snow as before (there is no shadow behind walls), falling flakes (weather, client snow, particles) still fall straight down, and the thaw brings back every original block, under roofs as well. With the switch off, no new snow forms under roofs; snow that already lies there stays until it melts with the season or with `/winter thaw`.

The work stays small: only columns with lower ground on the windward side are looked at, at most 128 paths are traced per tick inside the existing pass, a path that would enter an unloaded chunk counts as blocked (no chunk is ever loaded for it), and nothing scans the area around players.

## Christmas lamps (1.35.0)

Look at a glass block and type `/winter lamp` (or `/winter lamp add` and `remove` for a box of blocks, or the admin menu). While it is winter the block changes colour for nearby players; the world keeps the real glass. `lamps.color-mode` in `config.yml` decides how the colours are shared:

- `per-lamp`: every lamp has its own start colour, speed and direction, fixed by its position, so lamps next to each other show different colours and the pattern is the same after every restart. Default on new installs.
- `per-chunk`: all lamps in one chunk show the same colour; every chunk has its own.
- `sync`: all lamps follow one clock, the look of 1.34.0 and older. A server that already had a `config.yml` gets this value written on its first start with 1.35.0, so nothing changes until you change it.

`lamps.palette` is the list of glass colours the lamps cycle through (default red, lime, yellow, light blue, orange); more colours make two lamps showing the same colour at the same moment less likely. `lamps.period-ticks` sets the time between colour changes, `lamps.range` how far from a player lamps are animated, `lamps.enabled` is the on/off switch in `/vadmin features`. The mode and the palette are not switches; change them in `config.yml` or in the Core config editor and apply with `/winter reload`.

## Minecraft 26.4 Deep Freeze (1.34)

On a Minecraft 26.4 or newer server, 1.34.0 adds five winter features built on the new 26.4 blocks and mobs. On 26.3, 26.2 and 1.20.6 the plugin behaves as before and ignores their keys.

- **Frostbites:** a zombie that stays outside under the open sky in deep winter or in a blizzard zone turns into the vanilla frostbite, like a zombie in powder snow. Leather armour keeps it a zombie. Keys: `frostbites.enabled`, `min-strength` (0.9, from which winter strength the weeks count as deep winter), `chance` (0.5, share of zombies that turn), `exposure-seconds` (30), `max-nearby` (6 within 32 blocks).
- **Freezing effect:** where the plugin freezes players for damage (`cold.damage`, or a blizzard zone with damage), fully frozen players get the vanilla Freezing effect: they shiver, then take damage over time and walk slower. A fire or campfire nearby, a roof or full leather ends it. Key: `cold.freezing-effect.enabled`.
- **Brittle ice:** ponds and lakes freeze to brittle ice first and harden to ice later, so the outer edge of the frozen area stays brittle (`frost.brittle-ice.edge-blocks`, default 3). Brittle ice cracks under players and mobs like in vanilla and breaks into the water below; the thaw goes back ice, brittle ice, water. Protected regions stay ice-free. Key: `frost.brittle-ice.enabled`.
- **Icicles:** icicles hang from roof edges where wind-blown snow lies below them. They grow longer in deep winter, never form in closed rooms or next to a light, always leave room to walk under them, drip during the thaw and melt away; breaking them gives no items. Keys: `snow.icicles.enabled` (needs `snow.wind-blown.enabled`), `min-strength` (0.5), `share` (0.45), `max-length` (2).
- **Advent doors:** doors 8, 11, 17 and 20 hold snow bricks, ice crystals, packed ice bricks and the music disc "Flurry". Change them under `advent-calendar.deep-freeze.doors`; on older servers these doors keep their old gifts. Key: `advent-calendar.deep-freeze.enabled`.

None of them writes chat messages: they show in the world with vanilla sounds.

**How to switch them on.** On a new install everything is on from the start (with Vystorm Core 0.85.0 or newer); switch off what you do not want in `/vadmin features` or the optional setup (`/vadmin setup WinterIsComing`). On a server that already runs Winter, open `/vadmin features` and check or switch on `frostbites.enabled`, `cold.freezing-effect.enabled`, `frost.brittle-ice.enabled`, `snow.icicles.enabled` and `advent-calendar.deep-freeze.enabled`, or set them to `true` in `config.yml` and run `/winter reload`. They apply at once.

## Feature switches (1.24.0)

Every feature has its own on/off switch in `config.yml`. All switches are listed with a readable name and a one-line description in `/vadmin features` (Vystorm Core 0.65.0) and apply at once, without a restart. New switches are written into an existing `config.yml` on the first start, with their comments (a backup `config.yml.bak-<time>` is made first). A missing key means "on", so a server keeps the behaviour it had. A fresh install (1.33.0, Vystorm Core 0.84.0) starts with every gameplay feature (snow and ice, weather, cold, storms, winter mobs, sledding, holidays and rewards, seasons) switched off: choose what you want in the setup (`/vadmin setup WinterIsComing`). Existing servers keep their settings.

- Master switch of the snow: `snow.enabled`. Off: no new snow or ice forms, and what lies stays as it is until `/winter thaw` (which still removes it and brings the original blocks back) or until the switch is on again.
- Snow details: `snow.spring-thaw.enabled`, `snow.drifts.enabled`, `snow.soft-edges.enabled`, `snow.wind-blown.enabled` (1.25.0), `season-spots.enabled`, and the older keys `snow.cover-leaves`, `snow.cover-small-plants`, `snow.remove-tall-plants`, `snow.ramps`, `snow.cover-stairs-and-slabs`, `protection.protect-core-regions`, `frost.enabled`, `build-mode.enabled`, `seasons.enabled`; snow-free building (1.28.0): `build-mode.halo.enabled`, `build-mode.under-blocks.enabled`.
- Weather and cold: `weather.enabled`, `weather.packet-snow`, `weather.warm-biome-particles`, `snowfall.enabled`, `storms.enabled`, `storms.darkness`, `cold.enabled`, `cold.damage`, `cold.breath`, `cold.warnings`, `cold.hot-meals.enabled`, `cold.warm-hands.enabled`, `cold.reserve.enabled`.
- Holidays and games: `holidays.enabled` (master for gifts, countdown and fireworks), `holidays.countdown.enabled`, `holidays.advent`, `holidays.christmas`, `holidays.new-year`, `holidays.fireworks`, `advent-calendar.enabled`, `advent-calendar.catch-up`, `advent-calendar.join-reminder`, `snowball-fight.enabled`, `snowball-fight.duels.enabled`, `snowball-fight.hit-chill.enabled`, `community-missions.enabled`, `sledding.enabled`, `sledding.runs.enabled`, `lamps.enabled`.
- Administration: `admin-menu.enabled`, `date-tools.enabled` (`/winter preview`, `setdate`, `resume`), `world-events.enabled`, `spawns.enabled`, `tutorial.enabled`, `rankings.enabled` (1.26.0, the rankings below).

The older keys keep their names and still work; they are declared as switches so they show in `/vadmin features`. `season-spots.only-inside` is still read as before. Values that switched a feature off before (`drift-strength: 0`, `transition-blocks: 0`, `warm-food: 0`, `hand-warmers: []`, `chill: 0`) keep that meaning.

A command of a switched-off feature answers "This feature is switched off on this server." Its entry in tab completion and help disappears at once and comes back when the switch is on again. A command that also needs another switch (`/winter duel` and `/winter surrender` need `snowball-fight.enabled`, `/winter sled` needs `sledding.enabled`; the date and lamp buttons of the admin menu need `date-tools.enabled` and `lamps.enabled`) stays listed and names that switch: "This needs “Snowball fights” (snowball-fight.enabled), which is switched off on this server." Stored data (scores, sled times, spots, calendar doors, gifts in the pouch) is kept. `/winter status`, `/winter thaw`, `/winter reload`, `/winter claim` and `/winter claims` always work: they show the state, undo the snow, apply the switches and hand out what players already earned.

## Placeholders (1.24.0)

With Vystorm Core 0.65.0 the plugin registers the namespace `winter`. Each value works as `%vystorm_winter_<key>%` (also through PlaceholderAPI) and as `{winter:<key>}` in Vystorm texts. `/vadmin placeholders winter` lists them. A value whose feature is switched off is empty.

| Key | Value |
| --- | --- |
| `phase` | Season phase: `OFF`, `FROST`, `WINTER` or `THAW` |
| `strength` | Snow strength in percent, 0 to 100 |
| `holiday` | `NONE`, `ADVENT`, `CHRISTMAS` or `NEW_YEAR` |
| `season_year` | Year in which the current season started |
| `date` | Winter date, the test date while one is set |
| `days_to_next_milestone` | Days to the next peak, thaw or end |
| `active` | `true` or `false`: winter is active in the player's world |
| `cold`, `warmth_seconds`, `cold_protection` | Cold of the player in percent, seconds of stored warmth, protection in percent |
| `snowball_hits`, `snowball_wins`, `snowball_rank` | Snowball scores of the current season |
| `calendar_opened`, `calendar_waiting` | Advent doors opened this year and waiting today |

Examples: `%vystorm_winter_phase%` shows `WINTER`, `{winter:cold}` shows `35`. `phase`, `strength`, `holiday`, `season_year` and `active` also answer off the server thread (scoreboard and tab plugins); the other values answer on the server thread.

## Rankings (1.26.0)

With Vystorm Core 0.67.0 or newer the plugin offers two rankings of the current winter season. They read the snowball leaderboard in `snowball.json`, so offline players are included; only names and numbers are shown. A new season starts both with an empty board, as the leaderboard always did.

| Source id | Counts |
| --- | --- |
| `winter:snowball-hits` | Snowball hits on other players in this winter season |
| `winter:snowball-wins` | Snowball duels won in this winter season |

Vystorm Boards 1.21.0 or newer shows them on a board; put a text element above as heading:

```yaml
elements:
  - {type: text, text: "<aqua>Best snowball throwers", x: 16, y: 12, size: 22}
  - {type: top, source: "winter:snowball-hits", x: 16, y: 48, width: 480, rows: 10, highlight: true}
```

Placeholders, with `<key>` = `snowball-hits` or `snowball-wins` and `<n>` = 1 to 100: `%vystorm_winter_top_<key>_<n>_name%`, `%vystorm_winter_top_<key>_<n>_value%` (formatted in the viewer's language; `_raw` for the plain number), `%vystorm_winter_rank_<key>%` and `%vystorm_winter_value_<key>%` for the viewer (`-` if none). Short form in Vystorm texts: `{winter:top_snowball-hits:1:name}`, `{winter:rank_snowball-wins}`. `/vadmin placeholders rankings` lists them. Switch: `rankings.enabled`; with `snowball-fight.enabled` off neither ranking is offered, with `snowball-fight.duels.enabled` off only `winter:snowball-wins` is gone. With an older Core the plugin offers no rankings and works as before.

## Visible snowfall (1.22.0)

White dust particles fall around every player, independent of the real weather and the biome, and only that player sees them. On by default (since 1.35.0; servers with an explicit `snowfall.enabled` keep it):

```yaml
snowfall:
  enabled: true
  amount: 200         # flakes per player per second (1..400)
  radius: 10          # half width of the snow box in blocks (4..24)
  height: 8           # height above the player (3..16)
  flake-size: 1.5     # 0.5..2.0
  only-under-sky: true   # no flakes under a roof
  only-in-winter: true   # only while the plugin's winter is active in that world
```

`/winter reload` applies changes. Players switch it for themselves with `/winter snowfall` (permission `winter.snowfall`, default true; stored through Core's player preferences). With season spots, flakes fall only inside the spots. `/winter status` shows the state and the winter admin panel has a "Snowfall amount" slider (0 = off). The "snow speed" slider is about snow on the ground, not about falling snow.

## Sledding (1.18.0)

Boats glide faster on snow and downhill. Admins set up timed sled runs (`/winter sled create` / `finish`); players race for the ten best times (`/winter sled top <run>`).

## Community winter missions (1.14.0)

`/winter missions` shows the whole server's progress toward seasonal snowball, hot-meal and Advent-calendar goals. Real accepted snowball hits, consumed stews and newly opened Advent doors contribute in enabled winter worlds. Cancelled events, Creative/Spectator play and administrator date overrides do not contribute.

Configure up to 16 goals under `community-missions.goals`, each with `objective` (`SNOWBALL_HIT`, `HOT_MEAL` or `ADVENT_DOOR`), `goal`, reward `Material` and `amount`. Defaults are 100 snowball hits, 50 hot meals and 24 Advent doors. The first contribution freezes that season's objective, target and reward, so editing a live goal cannot change its earned reward. Give a new goal a different ID when you intentionally want another mission.

Progress is saved atomically in `community-missions.json` before completion is announced. Every player with `winter.missions` (default true) receives each completed goal once per season through the existing Core RewardPouch; eligible players who join later can collect it too. `/winter claim` retrieves pending rewards, one entry per use. The permanent season/goal receipt prevents duplicate rewards after reloads, reconnects and restarts. Disabling missions pauses progress and new credits; existing pouch entries remain claimable. All new text is included in English, German, Simplified Chinese, French, Brazilian Portuguese, Italian and Russian.

[Download on Spigot](https://www.spigotmc.org/resources/140367/)

Free seasonal winter Java plugin, powered by **Vystorm Core 0.84.0+**. Plugin bytecode requires Java 21 or newer; use the Java version required by your server (Java 25 for current 26.x servers). The build compiles against Paper 26.2 and, in the `compat1206` check, against Paper 1.20.6; Spigot and CraftBukkit 26.3 were last started with Winter 1.13.0 (see `release/VALIDATION.md`, where real-server results and tested versions are recorded).

Snow gradually accumulates between configurable calendar dates, including tree canopies. Owned snow can stack beyond one block (eight layers per block); the default maximum total depth is 12 layers and the configurable range is 1–64. Surface water freezes outward from natural-looking shores, within a configurable ocean/inland distance budget. February thaw gradually restores plugin-owned snow/ice. Only loaded chunks are processed, with bounded column, mutation and shoreline-search budgets. Every changed position is recorded with its original block data before the edit, in a compact record stored inside its chunk (since 1.24.2), so the record is always saved together with the chunk's blocks; only loaded chunks are held in memory. A change is recorded at the end of one tick and applied at the start of the next, after rechecking the block, chunk, protection and reload generation. A position whose original block is back leaves the record.

## The Winter menu (1.28.0)

Players type `/winter` and get the Winter menu instead of the status lines: the season phase, the snow strength and the date, their own cold, stored warmth and equipment protection, a switch for the falling snow around them (`winter.snowfall`), the community missions with their progress (`winter.missions`), a Claim button for gifts and mission rewards (`winter.claim`) and a Snowball duel button (`winter.snowball`, duels on). With Vystorm Core 0.71.0 or newer the duel button opens Core's player picker (online and nearby players; players who cannot take part right now are greyed out); with an older Core the menu asks for the player's name. The menu is also in `/vmenu` (World), is a Vystorm Screen where one can be shown and a chest menu everywhere else. Parts of switched-off features are left out. All commands stay: `/winter status` still prints the status lines, and the console still gets them for `/winter`. Admins keep `/winter admin`.

## Building in winter (1.28.0)

- **Snow-free building:** open the Winter menu (`/winter`) and switch on "Snow-free" (or type `/winter build`). The plugin's snow and ice within `build-mode.radius` blocks (default 24, at most `max-radius`) of the spot where you switched it on go back to the blocks that were there before winter, nearest first, within a few seconds (64 blocks per tick, `clear-per-tick`). No plugin snow or ice forms there while it is on and for `after-minutes` (default 30) after you switch it off or log out; then the snow comes back slowly with the normal passes. Switching it on somewhere else moves your area. Permission `winter.build` (everyone); one area per player, `max-areas` (16) on the server at once, `winter.build.unlimited` (ops) is not counted and has no cooldown.
- **Protected plots:** only the columns you may build in are cleared (Vystorm Core 0.69.0 or newer asks the same build check bulk edits use: regions, claims, Protect; with an older Core, regions with `build: false` are left out). Where you may not build at all, the snow stays.
- **Without a click** (`build-mode.halo.enabled`, off by default): when an admin switches it on, every block a player places, or breaks near the surface, keeps a circle of `halo.radius` (6) blocks around it free of the plugin's snow and ice for `halo.minutes` (30), so a new roof, wall, path or pool is not snowed over or frozen while someone builds. Snow next to a new block then goes away, which is why it is off unless you choose it; the "Snow-free" switch above is the normal way. Shovelling the plugin's snow by hand keeps that spot clear for good.
- **No floating blocks** (`build-mode.under-blocks.enabled`): a block you place on the plugin's snow or ice keeps that snow under it through the thaw instead of ending up a block above the ground in spring.
- It is still winter in a snow-free area: cold, storms and falling snow do not change. For a place that stays snow-free for good (a spawn, a town), use a season spot (`/winter spot`) or a region with the flag `winter` set to false; the admin panel's Building tab shows the areas in use.

## Install

Install Vystorm Core and this JAR in `plugins/`. Start once, set the explicit `worlds` allowlist and dates in `plugins/WinterIsComing/config.yml`, then `/winter reload`. Defaults: November 15 start, December 24 peak, February 1 thaw, March 1 end, Europe/Vienna timezone. Nether and End are excluded. Core regions are protected by default; a region's `winter: true` flag opts it in. Other protection plugins may cancel proposed `BlockFormEvent`s; explicit Core regions are recommended.

`/winter status`, `/winter preview YYYY-MM-DD` (read only), `/winter setdate YYYY-MM-DD`, `/winter resume`, `/winter thaw`, `/winter reload`, `/winter claim`, `/winter claims`, `/winter calendar`, `/winter snowball`, `/winter duel <player>`. Administrative actions require `winter.admin`; gifts require `winter.claim` (default true), which also lets players list their pending gifts with `/winter claims`. `setdate` changes the world gradually and persists until `resume`; it cannot mint gifts. `thaw` continues across restarts until `resume`. Date arguments tab-complete today and the current or upcoming season boundaries; outside the season, `/winter status` also shows when the next winter starts. New messages (`invalid-date`, `next-season`) fall back to the bundled texts, so existing language files need no changes.

## Snow depth and upgrading

`/winter warmth` (German: `/winter wärme`) shows your current cold percentage, remaining stored warmth in seconds and equipment protection against ambient cold. It also explains how to warm up. Available to all players; reads existing cold state and equipment without scanning blocks or changing gameplay. The displayed equipment protection does not cover vanilla powder-snow damage.

```yaml
snow:
  max-layers: 12
  cover-leaves: true
```

`max-layers` is total column depth, not a per-block limit: 8 is one block,
12 is one and a half, and 64 is eight blocks. Actual depth varies with the
season and local variation. Stacks grow from the bottom and melt from the top;
clearing a lower owned snow block also clears its owned upper stack. Leaf
cover can be disabled independently. To preserve ornamental gardens, set both `snow.cover-small-plants` and `snow.remove-tall-plants` to false.

Existing configs retain their previous depth (often 3). Set `max-layers: 12`
and run `/winter reload` for the thicker default; a missing `cover-leaves`
setting defaults to true. Keep the existing world and plugin journals when
updating from 1.0.x. No journal schema migration is needed.

## Integration and holidays

Core owns scheduling, localization, regions, versioned settings state and a dedicated world-event domain. Optional SpawnDirector consumes Core skeleton/spider/creeper weight multipliers while retaining spawn caps, protection and anti-farm rules. WorldDirector can observe the shared winter/holiday event catalog. Neither director is required. No separate spawning engine or replacement of the global Core event provider is installed.

Advent gifts are available once per Advent week, Christmas gifts once per calendar year and New Year gifts once per New Year. Christmas dates are configurable. A real-time New Year countdown and harmless particle fireworks run at loaded world spawn locations. Missed midnight celebrations are not replayed. The release does not include custom bosses, structures or a quest engine.

## Operational limits

- With `weather.packet-snow: true`, Core sends a client-only snowy-biome view to players in controlled worlds. This uses vanilla snowy-plains visuals, leaves stored/server biome data unchanged, and observes `snow.excluded-biomes`. Players on unsupported runtimes use snow particles when `weather.warm-biome-particles` is enabled; set `weather.packet-snow: false` to use particles everywhere. The packet view is restored on thaw, reload, world changes and plugin disable.
- Frost searches stop at unloaded chunks or their search budget. Shoreline searches have their own per-tick budget (half of `frost.search-budget` in cells, at least one search per tick) and never hold up the snow; a search only reaches as far as the frost of that day. A deep natural-material shoreline is required; artificial islands made from those same materials cannot be reliably distinguished from generated land.
- Original natural snow/ice is never adopted. Artificial ice/snow cannot be harvested for drops. Clearing it relinquishes that position permanently. Player block placements also relinquish tracked positions. Restore compares block data and leaves mismatches alone. External editors that silently replace a block with identical data cannot be distinguished; exclude their regions first.
- Bulk edits (1.27.0): edit tools built on Vystorm Core 0.69.0 or newer, such as `/vedit` of VystormBuild, write large boxes without the usual block events. With Core 0.69.0 or newer the plugin follows those edits chunk by chunk: a block an edit writes over the plugin's snow or ice stays when the snow melts, and snow that an undo brings back melts in the thaw as before (remembered for up to 100,000 positions per world until the server restarts). With an older Core the plugin runs as before without this.
- The restoration records live in the world's chunks (persistent chunk data, key `winteriscoming:tracked`): back up the world and `state.json` together. A chunk record that cannot be read is left untouched and the plugin leaves that chunk alone. The old `blocks.jsonl` of 1.24.1 and older is migrated chunk by chunk when the chunks load (a copy stays as `blocks.jsonl.bak-1.24.1`); keep it until `/winter status` no longer lists old positions. Corruption of the old journal fails closed. `performance.max-tracked-blocks` is a safety limit for the positions in memory; the limit in use grows with the loaded chunks, and reaching it stops expansion with a console message and a line in `/winter status`, while existing restoration continues. Use `/winter status damaged` to list unreadable chunk records encountered during this run. Removing the JAR does not remove existing snow/ice: run `/winter thaw` and load affected chunks first. The tracked-position count covers loaded chunks only. A zero count cannot verify that unloaded chunks in every world have thawed. Keep a restorable world backup.
- Gifts use Core 0.33.0 RewardPouch with stable seasonal credit IDs, inventory receipts and recovery. Full inventories retain gifts in the pouch; `/winter claim` can collect pending gifts after the holiday. Temporary managed visits block delivery. Conflicting interrupted deliveries require administrator review; never delete the reward ledger or player receipts. Keep player data, `rewards/winter/`, journal and state in consistent backups.
- No automatic live-server deployment or external command rewards.

## Build

`JAVA_HOME=/path/to/jdk-25 ./gradlew build --offline --max-workers=2 --no-daemon --project-cache-dir build/gradle-cache -PvystormCoreJar=/path/to/Vystorm_Core.jar` (without `-PvystormCoreJar`, the build uses `libs/Vystorm_Core.jar`)

`check` includes `compat1206` (all main sources compiled with release 21 against Paper 1.20.6) and `compat1206Test` (compatibility tests using the release classes with the old API). The offline libraries default to `<home>/source/tools/smoke-1206/libraries`; override with `-Ppaper1206Libraries=/path/to/1.20.6/libraries`. Build with JDK 25; every source set emits Java 21 bytecode. All current features use APIs available on 1.20.6, so no separate modern adapter module is necessary.

On 1.20.6, Core does not support client biome packet snow: `weather.warm-biome-particles: true` provides the existing cosmetic particle fallback, with one console notice per plugin instance. Terrain snow/ice, cold, warmth reserves, the chest calendar, gifts and snowball duels remain available. Custom material settings must name materials present on that server; invalid settings retain their existing validation errors. Winter uses Core's shared compatibility package; Winter 1.24.0 requires Core 0.65.0 or newer on every supported server.

`./gradlew integrationJar` builds the test-only acceptance plugin. Never install the acceptance plugin on a live server: it constructs an isolated fixture, changes dates and stops its test server.

No license activation or paid feature gate.

### Winter landscape details (1.1.0)

`snow.cover: smooth` (1.27.0, the default) gives every biome its own depth from
`snow.biome-depth` (a share of `snow.max-layers`: snowy peaks, slopes and groves 1,
taiga 0.85, plains and forests 0.7, rivers and stony shores 0.5, swamps 0.45,
beaches 0.4, jungles 0.25, savannas 0.2, deserts and badlands 0). The share is
averaged over the biome cells around each block, so a border becomes a slope about
20 blocks wide. In front of a step the snow builds a ramp that falls 1.5 layers per
block, the top edge of a step loses a little, an even slope keeps its depth, and next
to a roof edge or a tree crown the open snow drops to 6 layers at the roof line and
9 one block further out. Biomes with a share below 0.35 stay patchy all winter. The
first snow lies in small patches. Biomes of other plugins get a share from their
temperature (biomes without rain at most 0.2). `snow.cover: classic` keeps the look
of 1.26.0 and earlier, described below.

`snow.drift-strength: 0.45` creates smooth patches of different snow depths (with
`cover: smooth` they vary the depth by about 11 percent over 30 blocks).
The range is 0–1; 0 gives uniform depth. `snow.max-layers` remains the total
ceiling (12 layers by default). This is a deterministic terrain pattern,
not a wind or physical snow transport simulation.

`snow.transition-blocks: 4` tapers snow on the permitted side of Core protection
and excluded-biome boundaries. Set 0 to disable (maximum 12). No protected
blocks are touched and no neighboring chunk is force-loaded. Newly loaded
chunks catch up gradually through the normal budgeted terrain queue.

`snow.cover-small-plants: true` temporarily covers SHORT_GRASS, FERN and the
other small plants as soon as the column gets snow, with one layer like the bare
ground next to it (until 1.24.0 only from four layers on). The durable journal keeps their exact
original block data, including across restarts; thaw or disabling coverage
restores them. Player replacements take precedence. By default, snow can cover small flowers and temporarily remove both halves of tall plants. Crops and containers stay in place. Clearing artificial snow creates no
free snow drops. The feature uses the existing block-form protection events.

### Native snowfall through Core (1.2.0)

`weather.packet-snow: true` (also the default for existing configs) uses Core 0.33.0 to send snowy biome data to each player. Precipitation is vanilla client-rendered snow; no resource pack, ProtocolLib or client mod is required. Snow/ice placement remains a separate seasonal feature. The packet view changes client biome colours and potentially biome sounds, but never the saved biome or server spawning rules.

The view is per player across the controlled world, with the existing biome exclusions. While season spots limit a world (`season-spots.only-inside: true` and at least one spot there), the world keeps its own weather: players inside a spot get the snowfall as their personal weather and see only the spot as snowy biome (the part of the spots within about 32 blocks of them); players outside see the normal biome and weather. Storms and the cold also act only inside the spots. Core regions still protect terrain edits; they do not mask this cosmetic weather view. Newly delivered chunks receive the overlay through a bounded queue, so a brief original-biome appearance is possible. Changes from other biome-packet plugins are repaired every ten seconds. Set `weather.packet-snow: false` and reload to disable it.

### Cold and warmth (1.3.0)

While a world is in winter (not during thaw), survival and adventure players standing outside slowly get cold: the vanilla frost overlay creeps in, they walk a little slower and their breath becomes visible. At full winter during the day it takes about three minutes to get fully cold; nights (x1.5), snowfall (x1.3) and swimming (x2) are colder, and the season strength scales it.

- **Warm up**: fire, soul fire, lava, magma blocks and lit campfires, furnaces, smokers and blast furnaces within `warm-radius` (4 blocks) warm players quickly.
- **Shelter**: with a roof overhead or underground (sky light at head height below 12) players recover slowly.
- **Hot meals** (1.4.0): eating mushroom stew, rabbit stew, beetroot soup or suspicious stew removes `warm-food` (0.5 = half of full cold) at once; 0 disables it.
- **Clothing**: each leather armour piece blocks 25% of the cold; full leather makes players immune, just like vanilla powder snow.
- **Hand warmers**: a lantern or soul lantern in the main or off hand blocks as much cold as one leather piece (`cold.hand-warmers`, `[]` turns it off).
- **No damage by default**: `max-frost: 0.4` caps the effect at a light overlay (about 20% slower walking) and players are never fully frozen. `damage: true` lets the cold reach vanilla freeze damage.
- Action bar hints appear once when getting cold and while warming up at a fire. `/winter status` shows your current cold level. Excluded biomes, creative/spectator mode and dead players are never affected; inside powder snow vanilla takes over.

```yaml
cold:
  enabled: true
  max-frost: 0.4
  damage: false
  warm-radius: 4
  minutes-to-freeze: 3
  breath: true
  warnings: true
  warm-food: 0.5
```

Tested with unit tests (rates, leather, heat sources, freeze cap) and a server start on Purpur 26.2 with Core 0.39.1. Not yet tested in-game with a real client.

### Advent calendar (1.5.0)

A daily Advent calendar in a chest menu: 24 doors, scattered like on a real calendar, one small gift behind each from December 1 to 24. Players open it with `/winter calendar`, from the Core main menu (`/menu`, category World, shown in November and December) or with the clickable **[Open]** hint they get on join while a door is waiting.

- Today's door glows; click it to get the gift. Future doors show their date, opened doors show what was inside.
- Missed a day? With `catch-up: true` (default) missed doors can still be opened until December 31; with `false` each door only opens on its own day.
- Gifts go through the Core reward pouch with a stable ID per door and year, so a door can never pay out twice, not even after a crash. With a full inventory the gift waits in the pouch: the menu's gift button or `/winter claim` delivers it later.
- Only the real date counts (`/winter setdate` never opens doors), and doors open only in the configured winter worlds.
- Rewards are plain vanilla items, one `MATERIAL amount` entry per door (shorter lists repeat). The default list goes from cookies and candles via stews and leather armour to a diamond on December 24.

```yaml
advent-calendar:
  enabled: true
  catch-up: true
  join-reminder: true
  rewards: [COOKIE 6, SWEET_BERRIES 12, ..., DIAMOND 1]   # 24 entries in the bundled config
```

Permission `winter.calendar` (default: everyone). Opened doors are stored in `calendar.json` (current December only); the reward ledger stays in `rewards/winter/`.

### Snowball fights (1.5.0)

In winter worlds while the season runs (not during thaw), every snowball that hits another player counts: the thrower sees **Hit! 12 snowball hits this winter** in the action bar and climbs the seasonal leaderboard. Each hit also chills the target a little (`chill`, reduced by leather armour), so a snowball fight makes you want a campfire.

- `/winter snowball` shows your hits, duel wins and rank, plus the top 5 of the winter. The board starts fresh each season.
- **Duels**: `/winter duel <player>` or, on Core 0.43.0+, sneak and right-click a player and pick **Snowball duel** in the player menu. The other player gets clickable **Accept**, **Decline** and **Mute invitations** buttons. Use `/winter snowball invites` to change the invitation preference. Accept the invitation in chat or through the same player-menu entry. First to `duel-hits` hits wins (default 10); after `duel-seconds` (120) the leader wins, or it is a draw. Both duelists are topped up to `duel-snowballs` snowballs at the start. Leaving the server forfeits.
- Hits are counted at most once per second per thrower and target. Hits cancelled by PvP or region protection do not count, creative and spectator players are ignored, and nothing is rewarded except glory, so there is nothing to farm.

```yaml
snowball-fight:
  enabled: true
  chill: 0.05
  duel-hits: 10
  duel-seconds: 120
  duel-snowballs: 16
```

Permission `winter.snowball` (default: everyone). Scores are kept in `snowball.json` and written every 30 seconds and on shutdown.

Both features work with existing configs: missing keys use the defaults above, and new texts fall back to the bundled language files.

### Give up a snowball duel (1.8.0)

`/winter surrender` ends your running snowball duel immediately and awards your opponent one win, even if you were leading. Both players receive the result. German: `/winter aufgeben`; Simplified Chinese: `/winter 认输`. Requires `winter.snowball` (default: everyone), with no new configuration. Pending invitations stay unchanged. If time has already run out, the normal timed result applies. You can also surrender after leaving a winter world or after snowball fights have been disabled.

### Placeholder fix (1.3.0)

Messages up to 1.2.2 showed `<date>`, `<phase>` and similar instead of the values. 1.3.0 fixes the bundled language files and rewrites these placeholders in existing `plugins/WinterIsComing/lang/*.yml` once on start (backups end in `.bak-1.2`). Custom texts and colour tags stay untouched.
### Stored warmth (1.9.0)

Prepare for a winter journey at an existing heat source: once your cold reaches zero, another 20 seconds nearby fills a 60-second warmth reserve. It blocks additional ambient winter cold while you travel. Partial charges work too. Away from heat the reserve counts down, including under shelter or in leather armour; normal recovery still works. The charge survives a disconnect of up to five minutes and reloads with the same cold and reserve settings. Snowball chill and vanilla powder snow are unaffected.

Action bar hints announce a full or exhausted reserve (controlled by `cold.warnings`). `/winter status` shows the remaining seconds whenever a reserve is present. No new command or permission is needed.

| Configuration key | Default | Meaning |
| --- | --- | --- |
| `cold.reserve.enabled` | `true` | Enable stored warmth |
| `cold.reserve.charge-seconds` | `20` | Time at heat after fully warming up to fill the reserve (1–600) |
| `cold.reserve.duration-seconds` | `60` | Maximum protection time away from heat (1–600) |

Existing configs use these defaults for missing keys, following the existing config upgrade behaviour; custom values remain unchanged. No new terrain scans or tasks are added. Reserves expire five minutes after disconnect. Death, becoming ineligible for winter cold (including entering powder snow), changes to cold settings, administrative date changes and shutdown clear them. Heat sources and eligibility follow the existing cold settings.

## License

Copyright (c) 2026 Esoren

Versions after 1.22.1 are licensed under the GNU General Public License v3.0 (GPL-3.0), see [LICENSE](LICENSE).
Version 1.22.1 and earlier were released under the MIT License ([LICENSE-MIT-until-1.22.1.txt](LICENSE-MIT-until-1.22.1.txt)) and stay available under those terms.

## Support

Questions, bug reports and update news: [Vystorm Discord](https://discord.gg/U9DK6Huv7z)
