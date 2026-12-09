# Behavior

An animal whose species has a `behavior:` section decides what to do a few times a second. Behaviors are state
machines: files in `plugins/MAnimals/behaviors/`, which a species takes with `extends` and changes in its own
`behavior:` section. See `docs/examples/behaviors/` for the format. `/ma reload` applies changes, and a saved animal
comes back in the state it was in.

The numbers of this page can be changed in the [`behavior` section of config.yml](../configuration/config.md).

## Goals

`goal:` of a state, or the movement mechanic of the same name, says what the body does.

| Goal | What the animal does | Ends with |
| --- | --- | --- |
| `wander` | Walks to places within `r` blocks (8). | never |
| `graze` | Walks to the nearest block of `blocks` and looks down at it; the block stays. | `goal_failed` without such a block or a way to it |
| `flee` | Runs from `target` (`threat`) until `r` blocks away (16). | `goal_done` |
| `follow` | Keeps within `distance` blocks (3) of `target` (`herd`). | `goal_failed` without a target |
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
| `jump`, `leap` | `power` |
| `signal` | `name`; the receiver gets the event `signal:<name>` and learns who the sender fears |
| `goto` | `state` |
| `cooldown` | `state`, `time` |
| `var` | `name`, `set` or `add` |
| `message`, `actionbar` | `text` (MiniMessage), sent to a targeted player |
| `command` | `cmd`, run **by the console** once per target. Check what content packs run. |

`emotion`, `need`, `trust`, `give_item`, `drop`, `loot`, `place_block`, `break_block`, `damage`, `heal`, `effect`,
`chat_emote`, `throw_rider` and `notify_owner` are accepted and do nothing yet. A load names the words of this kind
that your behaviors use, targeters and events included.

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

## Targeters

`@self`, `@threat`, `@attacker`, `@herd{r}`, `@nearest{species, tag, r}`, `@players{r, owner_only}`,
`@block{type, r}`, `@var{name}`, `@home`.

`@owner`, `@rider`, `@target`, `@leader`, `@mate`, `@young`, `@parent`, `@station` and `@crop` find nobody yet.

## Events

`spawn`, `load`, `damaged{by}`, `low_health`, `sense{tag, r}`, `sound{type=thunder}`, `player_near{r}`,
`interact{item, bone}`, `day`, `night`, `weather_change`, `thunder`, `goal_done`, `goal_failed`, `signal:<name>`,
`timeout`.

`tag` is one of the `tags` of a species. The other events of the examples (`petted`, `fed`, `mount`, ...) load but
are not raised yet.

## Conditions

`night`, `time`, `weather`, `biome`, `block_below`, `light`, `sheltered`, `in_water`, `ridden`, `age`, `gene(...)`
and `near(tag, r)` have values. Needs, emotions, personality, stage, trust and owners are not there yet; the console
says so when a condition first asks for one.

## States in code

Addons register a `BehaviorStateType` in `AnimalModule.onLoad`; a behavior uses it as `class: <id>` with optional
`params:`.

## Carrier bodies

A [carrier](../configuration/species.md#carrier-bodies) has no AI of its own: the plugin pushes it towards its goal,
without finding a way around obstacles.
