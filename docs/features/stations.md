# Stations

A station is a block an animal looks for: a feeder, a drinker, a nest, an incubator, a stall, a coop or a hive
(R-STN-01). The plugin keeps every station of the world in an index by chunk, so an animal finds the nearest one
without the server scanning blocks every tick.

## Kinds of station

| Type | What an animal does there |
| --- | --- |
| `feed` | Eats one item out of the inventory of the block; the animal must be able to eat that item (see [Feeding](feeding.md)). |
| `water` | Drinks one level of a water cauldron and its `thirst` rises. |
| `nest`, `incubator`, `coop`, `hive` | A point of interest; the nests and the hives are used by later versions for eggs, incubation and honey. |
| `stall` | The home of an animal: it rests there, and the stall collects dirt. |

The built-in `stations` module registers these types. An addon may register its own `StationType` in
`AnimalModule.onLoad`, and `stations.blocks` of `config.yml` maps a block to it by type path or full id.

## Blocks

Which block is which station is written in `config.yml`:

```yaml
stations:
  search_radius: 16
  blocks:
    minecraft:barrel: feed
    minecraft:water_cauldron: water
    minecraft:hay_block: stall
```

The barrel and the water cauldron are the defaults; the other kinds have no default block, so a server chooses them.
A block becomes a station when it is placed and stops being one when it is broken: the index is filled by the block
events, never by a scan of the world. A station that was placed before the plugin started, or while its chunk was
unloaded, is not indexed until it is placed again; `/ma reload` does not rebuild the index either.

A feeder is any container block of `stations.blocks` with an inventory: put the food into the barrel, chest or hopper.
A drinker is a water cauldron; every drink takes one of its levels, so a full cauldron holds three.

The furniture of CraftEngine is not a station yet: the bridge recognises blocks, not furniture models.

## Searching

An animal looks for a station within `stations.search_radius` blocks (16 by default). The search reads the chunks of
that radius in the index and their stations, so no block is touched while an animal is deciding or walking. A
behavior may ask for another radius with `r`, but no search reaches further than `behavior.max_radius`.

## Behaviors

The `@station{type, r}` targeter finds the nearest station of a type; `type` is a path such as `feed` or a full id
such as `manimals:water`. The `use_station{type, r}` goal walks to the station and does what the type says:

```yaml
# behaviors/base/animal.yml
seek_water:
  animation: walk
  goal: use_station{type=water, r=16}
  after: 20s -> ^idle
```

The goal ends with `goal_done` after a mouthful, a drink or a rest, and with `goal_failed` when there is no such
station, it is out of stock or the animal has no need for what it gives (an animal without `thirst` does not drink).
The `eat` goal of [Feeding](feeding.md) falls back to the nearest feeder when there is no dropped food, and the `fed`
event of a feeder carries the item, its quality and whether it is the favourite food. A drink sends `drank{quality}`.

A behavior may also use the targeter for an action, such as `particles{p=flame} @station{type=feed}`.

## The stall

A stall is the home of an animal and keeps dirt (R-STN-03). Every animal within `search_radius` of a `stall` station
adds `stations.dirt_per_animal_hour` (0.25 by default) for the game time of its turn, up to a full load. A
right-click with a cleaning tool — a shovel by default, `stations.cleaning_items` — cleans the stall. A clean stall
has nothing to clean, and the tool does nothing then.

## Region ownership

Block events update the station index. The animal looks up its home during its simulation turn. On a regionized
server, the search skips foreign chunks and the goal checks ownership again before using a cached station.
[Folia support is not enabled](../development/region-scheduling.md).
