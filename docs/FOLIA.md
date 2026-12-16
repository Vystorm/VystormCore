# Folia and Vystorm plugins: scheduling through Core

Since 0.88.0 (capability `region-scheduling`) Vystorm Core schedules through `api.tasks()` and can run its tasks on
Folia. This page is for authors of Vystorm plugins. A plugin that does all of its scheduling through Core, as shown
here, can become Folia-safe without code of its own for Folia.

Core is marked `folia-supported: true` since 0.88.0. Folia refuses plugins without that line, so a plugin runs on Folia
only once it is marked too, after the checklist below and a Folia run (see "State" at the end for what Core leaves
off there).

## What Folia changes

Paper, Purpur and Spigot have one main thread that may touch every world, entity and player. Folia splits the world
into regions, and each region ticks on its own thread. Three rules follow:

1. `Bukkit.getScheduler()` and `BukkitRunnable` do not work. Every call throws `UnsupportedOperationException`.
2. A block, a block entity or an entity may only be touched by the thread that owns its region. A player belongs to
   the region he stands in, and the region moves with him.
3. Global things (world time, weather, console commands, your plugin's own bookkeeping) belong to the global region
   thread. That thread may not touch players, entities or blocks.

## The four kinds of work

Make one `TaskGroup` per part of your plugin and close it in `onDisable`. Every kind below is tracked, so
`cancel()` and `close()` stop all of them.

```java
TaskGroup tasks = core.tasks().of(this, "arena");
```

| Kind | Methods | Folia thread | Other servers |
|---|---|---|---|
| Global | `now(r)`, `later(delay, r)`, `timer(delay, period, r)` | global region | main thread |
| Region | `region(location, r)`, `regionLater(location, delay, r)`, `regionTimer(location, delay, period, r)`, `region(world, chunkX, chunkZ, r)` | owner of that chunk | main thread |
| Entity | `entity(entity, r)`, `entityLater(entity, delay, r[, retired])`, `entityTimer(entity, delay, period, r)` | owner of the entity; follows it | main thread |
| Async | `async(r)`, `asyncLater(delay, r)`, `asyncTimer(delay, period, r)` | no tick thread | Bukkit async |

Delays and periods are in ticks. Entity work does not run once the entity is gone (a player who left). In that case
`retired` runs instead, a timer stops, and `entity(..)` returns `null` when Folia already knows the entity is gone.

## Rewriting common code

| Before | Through Core |
|---|---|
| `Bukkit.getScheduler().runTask(this, r)` | about one player: `tasks.entity(player, r)`; about a place: `tasks.region(location, r)`; otherwise `tasks.now(r)` |
| `runTaskLater(this, r, 20)` | `tasks.entityLater(player, 20, r)` / `tasks.regionLater(loc, 20, r)` / `tasks.later(20, r)` |
| `runTaskTimer(this, r, 0, 20)` over all players | `tasks.timer(0, 20, () -> tasks.eachPlayer(p -> ...))` |
| `runTaskAsynchronously(this, r)` | `tasks.async(r)` |
| `new BukkitRunnable() { ... }.runTaskTimer(..)` | `BukkitTask t = tasks.timer(..)`, and `t.cancel()` inside |
| `callSyncMethod(this, c).get()` | `tasks.call(() -> ...).get()` or `tasks.call(entity, () -> ...)` |
| `if (!Bukkit.isPrimaryThread()) runTask(..) else run()` | `tasks.runFor(player, r)` or `tasks.runGlobal(r)` |
| `Bukkit.getScheduler().cancelTask(id)` | keep the `BukkitTask` and call `cancel()` (Core's Folia tasks have their own ids) |
| `entity.teleport(loc)` | `core.compat().platform().teleport(entity, loc, cause)` (starts `teleportAsync` on Folia) or `teleportAsync(..)` |
| particles in a repeating effect | `core.particle().repeat(this, location, effect, period, count)` |

Event handlers already run on the right thread for the player or block of the event. Opening a menu, sending a title or
changing the clicked block inside the handler stays as it is. Work you move to "one tick later" goes to `entity(..)`
for the player of the event, not to `now(..)`.

## Things that do not exist on Folia

Ask before you rely on them, and skip them with one console line:

```java
if (!core.tasks().supports(TaskGroup.ServerFeature.RUNTIME_WORLDS)) {
    core.tasks().unsupported(this, TaskGroup.ServerFeature.RUNTIME_WORLDS, "The arena world");
    return;
}
```

`ServerFeature` names: `runtime-worlds` (create, load or unload worlds while the server runs), `bukkit-scheduler`,
`main-thread`, `sync-teleport`, `scoreboards`. All of them are present on Paper, Purpur and Spigot. `unsupported(..)`
writes its line once per plugin, feature and text, and returns `false`.

`core.tasks().regionThreaded()` tells whether the server is Folia. `owns(location)`, `owns(entity)` and
`ownsGlobal()` tell whether the current thread may touch them.

## Commands from plugin code

Folia runs a console command only on the global region thread and a player's command only on that player's thread;
anywhere else `Bukkit.dispatchCommand` throws. Use Core:

| Before | Through Core |
|---|---|
| `Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line)` | `tasks.console(line)` (a `CompletableFuture<Boolean>`; on Paper it runs at once on the main thread) |
| `player.performCommand(line)` | `tasks.command(player, line)` |

On Folia the console command runs later, on the global thread: do not expect its effect on the next line of your code.
Core's own actions (menus from files, quest rewards, `api.actions()`) already do this.

## Your own maps and lists

On Folia two players in different regions are handled at the same time by two threads. A `HashMap` keyed by player
that both of their event handlers write breaks there (lost entries, endless loops). Use `ConcurrentHashMap` (or
`ConcurrentHashMap.newKeySet()`) for state per player, per entity or per block, and copy-on-write lists
(`CopyOnWriteArrayList`) for registrations that are read on every event. A `synchronized` block is fine for rare work,
but not around a lookup every event of every player makes. Note that `ConcurrentHashMap` does not take `null` keys or
values.

Callbacks that Core calls follow the same rule as events: a click on a Core menu, a picker result, a dialog answer, an
inventory watch for a player all arrive on the player's thread; an inventory watch for a chest arrives on the chest's
region thread; world-event expiry, the web platform and other global bookkeeping arrive on the global thread. Hand work
to the right thread with `tasks.runFor(entity, r)` or `tasks.region(location, r)` instead of touching the world from
there.

## Checklist for a plugin

1. No `Bukkit.getScheduler()`, `BukkitRunnable` or `callSyncMethod` left (search the code for them).
2. Timers that loop over `Bukkit.getOnlinePlayers()` use `eachPlayer`, and timers about one place use `regionTimer`.
3. No world scans (`world.getEntities()`, `getNearbyEntities`) from global timers. Scan from a region or entity task
   near the place.
4. No synchronous teleports, and no world creation without a `supports(..)` check.
5. No `Bukkit.dispatchCommand` from a player's or region's thread: `tasks.console(..)` / `tasks.command(..)`.
6. Maps and lists that event handlers of several players write are concurrent (see above).
7. Version gate `CoreApi.atLeast("0.88.0")` or `CoreApi.has("region-scheduling")` before using the new methods.
8. `folia-supported: true` in plugin.yml only after a Folia smoke run (the lead has a prepared script).

## State of Core (0.88.0)

Core is marked `folia-supported: true`. It was run on Folia 26.3 with a real client: menus as screens and as chests,
the config editor and feature switches, the resource pack, dialogs, player and world pickers with their particle
preview, a teleport and a player command from a menu action, regions, placeholders and a player quit, without a thread
error in the log.

- Scheduling: everything goes through `TaskGroup`; no Bukkit scheduler call is left.
- Global timers only hand out work. Screens, the dock, inventory screens, panels, client blocks, map walls, client
  biomes and chunks, models, picker previews and timeouts, poll and routine notices, web rights and client UI sends
  each do their part on the thread of the player, mob or region concerned. On Paper, Purpur and Spigot the same code
  runs inline on the main thread as before.
- Client packets are sent through the raw entity handle, so a send from any thread does not trip Folia's check.
- Chunk loads (`api.blocks().chunks()`) go through `getChunkAtAsync` and complete on the chunk's region thread.
- Console commands run on the global region thread, player commands on the player's thread.
- The world survey (`api.survey()`, since 0.88.1): its timer runs on the global region thread and only hands out work;
  each chunk's snapshot, persistent data stamp, ticket, block reads after a change and the storing of a finished survey
  run on the thread of that chunk's region. Survey listeners registered with `serverThread = true` are called there,
  on the thread of the region that owns the chunk of the call (`loaded` inside the chunk load event, as on Paper), so
  a listener may read that chunk but must hand work about players or other places to their own thread.
  `openCells().request(..)` completes on that region thread too. Pre-compute jobs (`/vadmin survey start`) run.

What stays off on Folia, each with one console line where it applies:

- Plugin worlds that are created, loaded or unloaded while the server runs (`runtime-worlds`): Worlds visits and
  arenas that need their own world.

Core itself does not use Bukkit scoreboards; a plugin that does asks `supports(ServerFeature.SCOREBOARDS)` first, as
Folia has no scoreboard manager.

Known limits: quest rewards that run console commands are handed to the global thread and counted as given (a failed
command is logged, not retried). Client blocks and map walls take one lock per feature; it is only taken while a
plugin shows such blocks or walls.
