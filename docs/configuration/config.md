# config.yml

`plugins/MAnimals/config.yml` is optional. `/ma reload` applies most settings.
[Module files](modules.md) override individual sections and control which mechanics
start. Only the boolean `true` enables [roleplay](../features/roleplay.md) when
the module files are first created. Switch changes require a restart.

Set `dev-mode: true` and run `/ma reload` to watch YAML files during development. The watcher checks the
configuration and content folders, including nested pack folders, every 20 server ticks. Two matching scans
after a change trigger a single reload. A failed reload logs the diagnostics and keeps the last good revision;
save the corrected file to try again. Set `dev-mode: false` to stop watching.

At startup and on reload, MAnimals checks `config-version` on server-owned content and `config.yml`.
Species and their templates use version 2; other files use version 1. Missing versions are treated as version 1.
Only after compilation succeeds are old files upgraded, with comments preserved. Originals are saved under
`.backup/<UTC-date>-<unique suffix>/` with their relative paths. Restore a file by copying it back and reloading.
The plugin leaves bundled files and pack originals alone. Use `/ma validate` for a read-only check.

```yaml
config-version: 1
dev-mode: false
rp:
  enabled: false  # initial value for missing modules/rp-*.yaml files
db:
  type: sqlite          # sqlite, mariadb or postgresql; restart after changing database settings
  file: manimals.db     # SQLite file, relative to the plugin folder or absolute; :memory: for a temporary one
  host: localhost       # MariaDB and PostgreSQL only
  # port: 5432          # if omitted: 3306 for MariaDB, 5432 for PostgreSQL
  name: manimals
  user: manimals
  password: ''
  pool: 4               # server connections; SQLite always uses one
storage:
  flush: 30s    # how often loaded animals are saved
animation:
  walk_speed: 0.2                     # blocks per second
  run_speed: 3.0
  idle_variants: { every: 8s..20s }
  anim_timeout: 3s
behavior:
  period: 5t            # interval between routine world scans at full detail
  force_priority: 100
  max_radius: 64        # blocks
  herd_radius: 16
  hearing_radius: 32
  threat_memory: 10s
  low_health: 0.25
  block_radius: 8       # at most 16
  wander_radius: 8
  flee_radius: 16
  follow_distance: 3
  jump_power: 0.5
  leap_power: 0.8
  carrier_speed: 0.15   # blocks per tick
  vanilla_tags: { wolf: [predator], fox: [predator] }
personality:
  spread: 0.15          # around the mean of the species
  inheritance: 0.5      # the share of the parents in a child, when breeding
traits:
  inherit_mult: 5       # a trait one of the parents has is this much as likely
  max_chance: 1         # the highest chance after the multiplier
emotions:
  threshold: 0.2        # the weakest leading emotion
  longing: { half_life: 1gd }
  fear: { half_life: 30s }
  panic:
    threshold: 0.8      # fear above this
    bravery_max: 0.3    # a braver animal never panics
simulation:
  lod:
    full_radius: 32       # blocks: full detail near a player
    simple_radius: 96     # blocks: simplified detail; further away the animal sleeps
    simple_every: 20t     # decisions of a simplified animal
    sleeping_every: 1m    # needs and mood of a sleeping animal
    sleeping_check: 20t   # how fast a sleeping animal wakes up
    full_check: 10t       # how often an animal at full detail looks for players
  budget:
    max_animals: 64       # animals served in one server tick
    max_ms: 4             # milliseconds one server tick may spend on them
    max_skip: 40          # an animal passed over this many times is served anyway
  catchup:
    max: 3gd              # the longest catch-up after a load
feeding:
  satiety: 20             # hunger points of a food of quality 3
  weight: 0.02            # share of the best weight a food of quality 3 adds
  grass_quality: 2        # what a mouthful of grass is worth
  item_quality: 3         # an item without its own quality
  search_radius: 8        # how far an animal looks for dropped food
card:
  gui: true               # the animal card on Shift+right-click
  tags: true              # the nameplate above an animal a sneaking player stands near
  tag_radius: 5           # blocks
stations:
  search_radius: 16       # how far an animal looks for a station
  blocks:                 # a block and the station type it is
    minecraft:barrel: feed
    minecraft:water_cauldron: water
  water_quality: 3        # what a drink of water is worth
  dirt_per_animal_hour: 0.25
  cleaning_items: [minecraft:wooden_shovel, minecraft:stone_shovel, minecraft:iron_shovel,
                   minecraft:golden_shovel, minecraft:diamond_shovel, minecraft:netherite_shovel]
```

| Key | Meaning |
| --- | --- |
| `db.type` | `sqlite` (the default, needs no server), `mariadb`, or `postgresql`. The database keeps the pedigree and the life journal; without a reachable database the plugin still runs with these features off. |
| `db.file` | The SQLite file, relative to the plugin folder unless absolute. Default `manimals.db`. |
| `db.host`, `db.port`, `db.name`, `db.user`, `db.password` | The database server and credentials. Defaults: `localhost`, port `3306` (MariaDB) or `5432` (PostgreSQL), database and user `manimals`, empty password. |
| `db.pool` | Connections of the server pool, from 1 to 64. Default `4`. SQLite always uses one connection. |
| `storage.flush` | A duration such as `30s` or `5m`, longer than 0. Default `30s`. Animals are also saved when their chunk unloads and when the server stops. |
| `model_readiness.pack_id` | UUID of the client pack containing the [BetterModel assets](../features/models.md#client-pack). Omit the section for vanilla presentation. A new carrier requires a nearby viewer who loaded this UUID. |
| `animation.walk_speed` | A body faster than this, in blocks per second, walks. Default `0.2`. |
| `animation.run_speed` | A body faster than this runs. Default `3.0`. |
| `animation.idle_variants.every` | A range such as `8s..20s`: the pause between the [idle variants](../features/models.md#animations) of a standing animal. Default `8s..20s`. |
| `animation.anim_timeout` | The longest a change of state waits for an animation of the model. Default `3s`. |
| `behavior.period` | Interval between routine world scans at full detail, at least `1t`. Default `5t`. [Events and timers](../features/behavior.md) run every tick. |
| `behavior.force_priority` | An interrupt of this priority or more leaves a state before its `min_time`. Default `100`. |
| `behavior.max_radius` | No search of a condition, event, targeter or goal reaches further. Default `64`. |
| `herd.radius` | Distance in blocks linking same-species herd members and the default for `@herd`. Falls back to `behavior.herd_radius`, then `16`. |
| `herd.defend_bravery` | Males above this bravery defend the herd. Default `0.7`. |
| `behavior.hearing_radius` | How far thunder is heard. Default `32`. |
| `behavior.threat_memory` | How long an animal remembers who hurt it. Default `10s`. |
| `behavior.low_health` | The share of health below which `low_health` happens. Default `0.25`. |
| `behavior.block_radius` | How far `@block` and `graze` look. Default `8`, at most `16`. |
| `behavior.wander_radius`, `behavior.flee_radius` | `r` of `wander` and `flee` when it is not written. Defaults `8` and `16`. |
| `behavior.follow_distance` | `distance` of `follow` when it is not written. Default `3`. |
| `behavior.jump_power`, `behavior.leap_power` | `power` of `jump` and `leap` when it is not written. Defaults `0.5` and `0.8`. |
| `behavior.carrier_speed` | How fast a carrier moves at speed 1, in blocks per tick. Default `0.15`. |
| `behavior.vanilla_tags` | Tags of vanilla entity types, such as `wolf: [predator]`; `@nearest{tag=predator}` finds them. Replaces the whole list. Default `wolf` and `fox` are `predator`. |
| `personality.spread` | How far a character axis of a newborn may be from the mean of its species. Default `0.15`. |
| `personality.inheritance` | The share of the two parents in an axis of a bred animal; the rest is a roll around the mean of the species. Default `0.5`. See [Genetics](../features/genetics.md#character). |
| `traits.inherit_mult` | How much more likely a trait is when one of the parents has it. Default `5`. |
| `traits.max_chance` | A chance of a trait never goes above this after the multiplier. Default `1`. |
| `emotions.threshold` | An emotion weaker than this does not lead. Default `0.2`. |
| `emotions.<name>.half_life` | The time in which an emotion loses half of its strength. Default `30s`; `longing` is `1gd`. |
| `emotions.panic.threshold` | Fear above this turns into panic for an animal with `bravery` below `bravery_max`. Default `0.8`. |
| `emotions.panic.bravery_max` | An animal this brave or braver never panics. Default `0.3`. |
| `simulation.lod.full_radius` | Within this many blocks of a player an animal runs at full detail: its decisions every tick and its effects. Default `32`. |
| `simulation.lod.simple_radius` | Within this many blocks, and further than `full_radius`, an animal runs simplified: decisions every `simple_every`. Further away it sleeps: no decisions, and its needs and mood once in `sleeping_every`. Default `96`. |
| `simulation.lod.simple_every` | How often a simplified animal decides, at least `1t`. Default `20t`. |
| `simulation.lod.sleeping_every` | How often a sleeping animal gets its needs and mood. Default `1m`. |
| `simulation.lod.full_check` | How often an animal at full detail looks for a player near it; its decisions still run every tick, and it drops to a lower level within this time after the last player leaves. At least `1t`. Default `10t`. |
| `simulation.lod.sleeping_check` | How often a sleeping animal looks for a player near it, so it wakes up within this time. At least `1t`. Default `20t`. |
| `simulation.budget.max_animals` | How many animals one server tick serves, not counting the overdue ones. Default `64`. |
| `simulation.budget.max_ms` | How many milliseconds one server tick may spend on the animals, not counting the overdue ones. The server learns what one animal costs from its past turns, so the first tick after a start serves up to `max_animals` animals before the limit applies. Default `4`. |
| `simulation.budget.max_skip` | A due animal passed over this many ticks is served at once, whatever the budget. Default `40`. |
| `simulation.catchup.max` | The longest game time that a load catches up on in one step, such as `3gd`. Default `3gd`. |
| `feeding.satiety` | Hunger points a food of quality 3 restores. Default `20`. |
| `feeding.weight` | The weight, as a share of the best weight, a food of quality 3 adds. Default `0.02`. |
| `feeding.grass_quality` | The quality of a mouthful of grass, 1…5. Default `2`. |
| `feeding.item_quality` | The quality of a food item that does not carry its own, 1…5. Default `3`. |
| `feeding.search_radius` | How far, in blocks, an animal looks for dropped food. Default `8`. |
| `card.gui` | Whether Shift+right-click with an empty hand or spyglass opens the [animal card](../features/card.md) inventory. Default `true`. |
| `card.chat` | Show the formatted animal card in chat when `card.gui` is `false`. Default `false`. |
| `card.tags` | Whether a nameplate with the name, the mood and the hunger of an animal rises above it for a sneaking player nearby. Default `true`. |
| `card.tag_radius` | How close a player has to be for the nameplate, in blocks, longer than 0. Default `5`. |
| `stations.search_radius` | How far, in blocks, an animal looks for a [station](../features/stations.md). Default `16`. No search reaches further than `behavior.max_radius`. |
| `stations.blocks` | A block id and the path or full id of the station type it is. Replaces the whole map; the default is a barrel for `feed` and a water cauldron for `water`. |
| `stations.water_quality` | What a drink of water is worth, a quality from 1 to 5; a quality 3 drink restores `feeding.satiety` of `thirst`. Default `3`. |
| `stations.dirt_per_animal_hour` | How much dirt one animal at a home station adds in a real hour, from 0 to 1. Default `0.25`. |
| `stations.cleaning_items` | The items that clean a stall with a right-click. Replaces the whole list; the default is the six shovels. |
