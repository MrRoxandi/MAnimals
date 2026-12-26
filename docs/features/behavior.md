# Behavior

Run `/ma docs export` to generate `plugins/MAnimals/docs/dsl.md` from this server's registries.
`supported` means an implementation exists. `requires_module` names a module to enable
for the server and profile. `requires_provider` names an integration. `reserved` words do
nothing and fail [strict pack validation](../configuration/packs.md). Check `/ma doctor`
for registrations and `/ma validate --profile` for effective capabilities.

An animal whose species has a `behavior:` section decides what to do a few times a second while a player is near
it. Further away it decides less often, and with no player within 96 blocks it does not decide at all; see
[`simulation`](../configuration/config.md). Behaviors are state
machines: files in `plugins/MAnimals/behaviors/`, which a species takes with `extends` and changes in its own
`behavior:` section. See `docs/examples/behaviors/` for the format. `/ma reload` applies changes, and a saved animal
comes back in the state it was in.

The numbers of this page can be changed in the [`behavior` section of config.yml](../configuration/config.md).

An [installed add-on](../api/README.md) can provide a state such as `class: truffles:hunting`.
Set optional arguments in the state's `params` map. `/ma docs export` lists registered
states and their declared choices. Include the qualified capability and its dependencies in
[named profiles](../configuration/profiles.md) that should run the state.

## Goals

`goal:` of a state, or the movement mechanic of the same name, says what the body does.

| Goal | What the animal does | Ends with |
| --- | --- | --- |
| `wander` | Walks to places within `r` blocks (8). | never |
| `graze` | Walks to the nearest block of `blocks`, eats it once (it becomes the block `to`, dirt by default) and looks down at it. | `goal_failed` without such a block or a way to it |
| `eat` | Walks to the nearest dropped item of the diet and eats one; without one, to the nearest feeder station. | `goal_done` after a mouthful, `goal_failed` without food |
| `use_station` | Walks to the nearest station of `type` and eats from it, drinks from it or rests there (see [Stations](stations.md)). | `goal_done` after use, `goal_failed` without such a station or when it is empty |
| `flee` | Runs from `target` (`threat`) until `r` blocks away (16). | `goal_done` |
| `follow` | Keeps within `distance` blocks (3) of `target` (`herd`). | `goal_failed` without a target |
| `hunt` | Pursues `prey` or `target=threat` within `r` and attacks a visible mob in reach. | `goal_done` after one attack, `goal_failed` if the target is lost |
| `move_to` | Walks to `target`. | `goal_done` or `goal_failed` |
| `look_at` | Looks at `target` (`players`). | `goal_failed` without a target |
| `stop` | Stands. | never |

`speed` multiplies the speed of the body, and `target` is the name of a targeter without `@`:
`flee{speed=1.6, target=players}`. A goal ordered by a mechanic lasts until the state of `activity` changes.

## Actions

```text
mechanic{key=value} @targeter{key=value} ?condition ~delay
```

Without a targeter an action is done to the animal itself. A targeter that finds nobody skips the action. For the
movement mechanics and `leap` the targeter says where to.

| Mechanic | Arguments |
| --- | --- |
| `animation` | `name`; played once |
| `sound` | `s`, `volume`, `pitch` |
| `particles` | `p`, `count`; only particles that need no extra data |
| `emote` | `icon` (MiniMessage text above the head), `time` |
| `tint` | `bone`, `color=#rrggbb`; without `color` the tint is taken off |
| `bone_visible` | `bone`, `visible` |
| `goal` | `name` and the arguments of that goal |
| `move_to`, `look_at`, `follow`, `flee`, `stop` | the arguments of the goal |
| `eat` | `r`; eats one dropped item of the diet (see [Feeding](feeding.md)) |
| `jump`, `leap` | `power` |
| `emotion` | `type`, `add`; raises the emotion of the animal or of the target by `add` (0…1) |
| `need` | `type`, `add`; changes the named need on the receiving animal |
| `throw_rider` | `chance` (always by default); ejects passengers |
| `signal` | `name`; the receiver gets the event `signal:<name>` and learns who the sender fears |
| `goto` | `state` |
| `cooldown` | `state`, `time` |
| `var` | `name`, `set` or `add` |
| `message`, `actionbar` | `text` (MiniMessage), sent to a targeted player |
| `command` | `cmd`, run **by the console** once per target. Check what content packs run. |
| `eat_crop`, `fertilize`, `till` | no arguments; the planting or the ground at the target. They need the [CustomCrops bridge](crops.md). |

The `trust` action is reserved. The `trust` condition below reads the current bond.

`goto`, `cooldown` and `var` change only the animal itself: another targeter than `@self` is an error. To reach other
animals, send a `signal`.

### Flows

```yaml
- sequence: [ ... ]                      # one after another, with `~delay` on the actions
- random:
    - { weight: 3, do: [ ... ] }
    - { weight: 1, do: [ ... ] }
- chance: 0.3
  do: [ ... ]
- repeat: 3
  every: 1s
  do: [ ... ]
- if: night
  then: [ ... ]
  else: [ ... ]
```

Write the actions as block lists (`- ...`): the braces of a mechanic break the `[...]` form of YAML.

## Templates

A behavior file in `behaviors/` may be `abstract: true`; a species (or another template) takes it with `extends` and
changes it in its own section:

```yaml
behavior:
  extends: [base/animal, herd]
  add_templates: [grazer]          # more templates after `extends`, at the end of the merge
  override: { activity.idle.animation: stand_idle }
  add: { activity.states.rear: { after: 2s -> ^idle } }
  remove: [activity.play]
```

Transitions and interrupts of every template of a region or a state are added together instead of replacing one
another. A stage of a species may bring templates of its own, so a young animal behaves like a young animal:

```yaml
stages:
  baby: { behavior: { add_templates: [young] } }
```

That compiles a behavior of its own for the `baby` stage; the other stages run the behavior of the species. See
[Stages and growth](../configuration/species.md#stages-and-growth).

## Targeters

`@self`, `@threat`, `@attacker`, `@herd{r}`, `@flock{r}`, `@roost{name}`, `@nearest{species, tag, r}`, `@players{r, owner_only}`,
`@block{type, r}`, `@station{type, r}`, `@var{name}`, `@home`.

For `legacy`, `@home` is the nearest stall ([station](stations.md)) within the station search radius.
Other profiles use the owner's [individual assignment](companions.md#home-and-travel).
The `pet` template's `move_to{target=home}` requires a fresh home order. A lost
destination fails the goal. Stall cleanliness still uses the nearest stall.

`@crop{r, ripe}` is the nearest planting of the [CustomCrops bridge](crops.md), ripe by default.

`@owner` and `@players{owner_only=true}` require a live, reachable owner in the same world.
An owner-directed `follow`, `move_to` or `look_at` stops and emits `owner_unreachable` and
`goal_failed` if the owner disappears, changes worlds or enters a blocked location.
Owner follow also stops after 100 movement attempts without at least half a block of progress.
The `pet` template switches to `stay` when the route fails, the owner leaves, or the animal
sleeps or unloads. Send a new follow command after returning.
[Manual recall](ownership.md#manual-recall) is a separate action.

`@rider`, `@target`, `@mate`, `@young` and `@parent` find nobody yet.

### Herds and predators

The `herd` species tag links nearby members of the same species into a group.
Members can be linked through a third animal. `@leader` picks the bravest adult,
breaking ties by age. The leader does not follow itself. A member that spots a
predator or takes damage warns the group with `signal:danger`. The `herd`
behavior sends brave males to defend and the others to flee.

For a hunting species, use `extends: [predator]` and set `predator_of: [chicken, rabbit]`
at the species root. Once hunger exceeds 0.5 the predator stalks nearby prey
and then dashes. Set `hunt_radius` and `dash_speed` in the behavior parameters.
To make outside mobs trigger alarms, add their entity types to `predator` in
`tags/entities.yml`.

## Events

`spawn`, `load`, `damaged{by}`, `low_health`, `sense{tag, r}`, `sound{type=thunder}`, `player_near{r}`, `player_group{r}`,
`interact{item, bone}`, `fed{item, quality, favorite}`, `drank{quality}`, `product{product, quality, station}`, `day`, `night`, `weather_change`,
`thunder`, `season_change{from, to}`, `goal_done`, `goal_failed`, `no_path`, `signal:<name>`, `timeout`. With
RealisticSeasons installed, `season_change` is raised when the season of the world turns; `from` and `to` are
`spring`, `summer`, `autumn` and `winter`. See [Seasons](seasons.md).

`tag` is one of the `tags` of a species. [RP interactions](roleplay.md) raise `rp`, `petted`
and `brushed`. [Riding](riding.md) raises `mount`, `dismount` and `ability`.
The pet module sends `command`, `owner_join` and `owner_leave`. For example,
`on: command{name=sit} -> ^sit` requires a reachable `sit` state. Use
`/ma explain <uuid>` to see which commands the live behavior can handle.

A Shift+right-click with an empty hand opens the [animal card](card.md) instead of doing nothing; a click with an
item still goes to feeding and to the animal first.

## Conditions

`night`, `time`, `weather`, `biome`, `block_below`, `light`, `sheltered`, `in_water`, `ridden`, `age`, `gene(...)`,
`bravery`, `aggression`, `sociability`, `curiosity`, `docility`, `emotion(...)`, `near(tag, r)` and
`holding(item|#tag)` have values. `holding` is true when a player around holds the item in either hand; the item is
`minecraft:apple`, the id of another provider, or a tag of [`tags/items.yml`](../configuration/tags.md).
`owner_online` checks presence, while `owner_near(r)` also requires a reachable location within `r` blocks.
Use `trust` for the animal's bond with its owner. With
PlaceholderAPI installed, `papi('%…%')` is the value of a placeholder for the rider of the animal; see
[Localization and placeholders](../configuration/localization.md). With RealisticSeasons installed, `season` is the
season of the world (`spring`, `summer`, `autumn`, `winter`) and `temperature` its temperature where the animal stands,
in degrees Celsius; see [Seasons](seasons.md).

An animal at full detail looks at these conditions once in five game ticks, while its events and timers are taken
every tick: a hit or a signal is never held back. A simplified animal looks at them at every decision
(`simulation.lod.simple_every`).

## Personality and emotions

Every animal has five axes from 0 to 1: `bravery`, `aggression`, `sociability`, `curiosity` and `docility`. A species
sets the mean of an axis with [`personality`](../configuration/species.md#character); a newborn animal gets a random
value around that mean, `personality.spread` wide (0.15 by default), and keeps it. Conditions use the axes directly:

```yaml
choose:
  options:
    - wander: 0.2 * curiosity
    - flee: 1.0 ?bravery < 0.3
```

An emotion has a strength from 0 to 1 and fades away: every `emotions.<name>.half_life` its strength is halved
(30 seconds by default, a game day for `longing`). Behaviors raise emotions with the `emotion` mechanic, and
`emotion(name)` in a condition reads the strength at that moment:

```yaml
triggers:
  - on: damaged
    do: [ "emotion{type=fear, add=0.4}" ]
  - on: petted
    do: [ "emotion{type=fear, add=-0.2}" ]
```

The strongest emotion above `emotions.threshold` (0.2 by default) leads, otherwise the animal is `calm`. The `mood`
region follows the leading emotion when it has a state of that name, else it goes to `calm` (`calm`, `fear`, `panic`…); give it those states to
let animations and conditions react. Fear above `emotions.panic.threshold` turns into `panic` for an animal with
`bravery` below `emotions.panic.bravery_max`; a braver animal stays afraid. The numbers are in the
[`emotions` section of config.yml](../configuration/config.md).

## States in code

Addons register a `BehaviorStateType` in `AnimalModule.onLoad`; a behavior uses it as `class: <id>` with optional
`params:`.

## Carrier bodies

A [carrier](../configuration/species.md#carrier-bodies) steers around obstacles using the larger of its
configured and live dimensions. Ground routes can climb or descend one block per step, including partial
surfaces. Swimmers need water. Flying and hovering carriers check overhead space, the flight ceiling and
`manimals-fly` along the route. An amphibious carrier uses its current medium. Routes stay in loaded chunks.
An addon can [replace carrier navigation](riding.md#flight-and-swimming) with `MAnimals.navigator(navigator)`.

Native mobs use Paper pathfinding. Both kinds share 64 steering steps and 8 searches per server tick.
Carrier searches expand up to 48 nodes with up to 512 distinct blocks per terrain probe. Cached routes
last at most 20 ticks; the next step is checked again before movement. Three consecutive obstructions or
stalls end a run. A stall means 20 steering attempts without moving a quarter block. A missing or unsafe
landing fails immediately.

`AnimalPathEvent` reports changes to `Reached`, `Blocked` (retry), `Deferred` (waiting for budget)
or `NoPath` (stopped). A failed route sends `no_path` and `goal_failed`. Use a rest state or wait for
a new command before trying again. `MAnimals.navigation()` exposes cumulative searches, deferrals,
pending steering and search turns, and flock work. See `NavigationLimits` for the caps.

### Companion cat

With the pet capability enabled, this activity starts stationary and waits for a follow command.
After losing its owner or failing to reach them, the cat needs a fresh command.

```yaml
behavior:
  regions:
    activity:
      initial: stay
      states:
        stay:
          goal: stop
        following:
          goal: follow{target=owner, distance=3, speed=1.0}
          transitions:
            - on: owner_unreachable -> stay
            - on: owner_leave -> stay
      interrupts:
        - on: command{name=follow} -> ^following
```

### City birds

For a flying [population](../configuration/populations.md), `move_to{target=roost}` lands at the
resident's own anchor. `move_to{target=roost, name=arch}` selects `arch` in the same habitat. Keep the
landing surface clear. `@flock{r=12}` selects nearby active members of the admission group, excluding
the sender. It works without the herd module. Groups contain at most 16 members. Flock lookups and
uncached herd elections share 16 turns per server tick; excess broadcasts are skipped.

`player_near` fires when the first passerby enters range and `player_group` when at least two are in
range. Spectators do not count. An addon can alert a loaded bird on its entity thread with
`core.control().emit(animal, "signal", mapOf("name" to "transport"))` or use `"noise"` as the name.
This example sends one alarm to the flock. Recipients take off without rebroadcasting it.

```yaml
behavior:
  regions:
    activity:
      initial: rest
      states:
        rest:
          goal: stop
          transitions:
            - on: signal{name=transport} -> alarm
            - on: signal{name=noise} -> return
            - on: signal{name=depart} -> escape
            - on: player_group{r=6} -> alarm
            - on: player_near{r=3} -> alarm
            - on: sense{tag=#predator, r=10} -> alarm
            - on: night -> return
            - on: weather_change -> return
        alarm:
          on_enter:
            - signal{name=depart} @flock{r=12}
          after: 1t -> escape
        escape:
          goal: flee{height=3, r=6}
          after: 2s -> return
        return:
          goal: move_to{target=roost}
          transitions:
            - on: goal_done -> rest
            - on: no_path -> rest
```

## Death

When the body dies, the animal's death is announced with its cause and its killer, and the loot is chosen: the own
`drops:` of the species, the `death_loot:` table of RoseLoot, or the vanilla drops. See
[Death and drops](death.md). A death is not a behavior event: the behavior of a dead animal is not ticked.
