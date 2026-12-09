# Species and breeds

One species is one file in `plugins/MAnimals/species/`. The path is its id: `species/horse.yml` is `manimals:horse`,
`species/fantasy/griffin.yml` is `manimals:fantasy/griffin`. A species may take values from `templates/` with
`extends`.

```yaml
name: '<white>Horse'
body: { type: HORSE, movement: ground }
modules: [manimals:needs, manimals:riding]
tags: [prey]
model:
  stages:
    baby:  { model: foal, scale: 0.6, duration: 2d }
    adult: { model: horse }
  animations:
    peck: eat                   # the model's `peck` stands for `eat`
    fallback: { run: walk }     # played when the model has no `run`
genes:
  speed:    { min: 0.18, max: 0.34, mutation: 0.01 }
  lifespan: { min: 30d, max: 60d }
  color:    { alleles: [W, B, s], dominance: W > B > s }
personality: { bravery: 0.2, sociability: 0.9 }
breeds: [arab, shire]
cosmetic_slots:
  saddle: { order: 2 }
  bows:   { bones: [cos#ear_l, cos#ear_r], max: 3 }
max_attached: 5
```

The plugin reads these keys now; it draws [models](../features/models.md), but nothing grows a stage or uses a slot yet.

| Key | Meaning |
| --- | --- |
| `body.type` | Required. A mob such as `HORSE` or `CHICKEN`, or `carrier`. `ARMOR_STAND` and other non-mobs are an error. |
| `body.hitbox` | `{ width, height }` in blocks, required for `carrier`; see [Carrier bodies](#carrier-bodies). |
| `body.remove_goals` | Vanilla AI goals taken from the body, replacing the default list; see [Vanilla AI](#vanilla-ai). |
| `body.movement` | Required: `ground`, `flying`, `water`, `amphibious` or `hover`. |
| `model.stages.<name>` | `model`, `item`, `scale` (default 1), `duration`, `rideable`. |
| `model.animations` | Names of the model mapped to standard names; `fallback` maps a standard name to another. See [Animations](../features/models.md#animations). |
| `modules` | Module ids; a name without `:` belongs to `manimals`. |
| `tags` | Tags of the species. |
| `genes.<name>` | Either `min` and `max` (numbers, or durations) with an optional `mutation`, or `alleles` with a `dominance` order that lists each allele. Names use `a-z`, `0-9`, `_`, `-`, `.`. |
| `personality.<axis>` | The mean of a character axis from 0 to 1; see [Character](#character). |
| `breeds` | Breed names, or a map of breeds. |
| `cosmetic_slots.<name>` | `order` (default 0), `bone` or `bones`, `max` (default 1). |
| `max_attached` | The most separate models attached at once. |
| `drops` | The own loot of the species: `entries` of `item`, `amount`, `chance` and `causes`, and `diseased_mult`; see [Death and drops](../features/death.md). |
| `death_loot` | The table of RoseLoot, `roseloot:<table>`, used instead of `drops` when the plugin is installed. |
| `products` | What the animal gives, by a timer or by a tool: `item`, `amount`, `every`, `tool`, `cooldown`, `station`, `consume_tool`; see [Products](../features/products.md). |

A new animal gets every gene at random, evenly between the bounds of its species. If you narrow the bounds later,
animals outside them are treated as being at the nearest bound; what is saved on them is not rewritten. A gene you add
later is rolled for the existing animals the next time they are loaded or the content is reloaded.

## Character

Every animal has five axes from 0 to 1: `bravery`, `aggression`, `sociability`, `curiosity` and `docility`. A species
sets the mean of an axis with `personality`; the axes it does not set are rolled around 0.5. A newborn gets a random
value in `mean ± personality.spread` of [config.yml](config.md), 0.15 by default, and keeps it for life. An animal
saved before its species had a `personality` section gets a character on its next load from its own seed.

A changed mean affects only animals spawned after the change. Conditions and utility choose use the axes as
`bravery`, `curiosity` and so on; see [Behavior](../features/behavior.md#personality-and-emotions).

## Vanilla AI

By default the body of an animal loses the vanilla goals that wander, panic, breed, look for food or follow food, so
an animal without a [behavior](../features/behavior.md) stands where it is. It still floats, looks around and keeps goals such as following
its parent.

`body.remove_goals` replaces the default list as a whole. Names are those of Paper's `VanillaGoal`, in lower case;
goals of other plugins are written as `plugin:name`. An empty list keeps every vanilla goal:

```yaml
body:
  type: SHEEP
  movement: ground
  remove_goals: [water_avoiding_random_stroll, panic, breed]   # sheep keep eating grass and following food
```

Goats, frogs, axolotls, camels and other mobs that vanilla drives with a "brain" instead of goals keep their AI.
Goals that were removed come back only when the chunk is loaded again, also after you shorten the list.

## Carrier bodies

A `carrier` is an invisible, silent pig without AI. The hitbox of a pig can only be scaled as a whole, so a carrier
gets the largest cube that fits into `width` and `height`: `{ width: 3, height: 2 }` gives 2 x 2 blocks. Players cannot
saddle, feed or leash it, and it drops nothing. A carrier is seen only through its
[model](../features/models.md); without one it is invisible.

Changing `body.type` of a species affects only newly spawned animals.

## Breeds

A breed can be declared in the species file or in its own file `breeds/<species>/<breed>.yml`; both are merged and
the file wins. A breed may set a display name and the mean of numeric genes, inside the bounds of the species:

```yaml
# breeds/horse/arab.yml
name: Arabian
genes:
  speed: { mean: 0.3 }
```

The mean is checked and stored but does not change newly spawned animals yet.

## Death and drops

An animal drops the `drops:` table of its species, or the `death_loot:` table of RoseLoot when that plugin is there;
without either it keeps the vanilla drops of its body. The reason of every death is recorded. See
[Death and drops](../features/death.md).

## Removing a species
Animals of a species that is no longer in the content are frozen: they stay in the world as vanilla entities (carriers
stay invisible), their data is kept, their time stops, and the server log has a warning. Restore the species file and run `/ma reload` to bring them back.
Keep the file name: renaming it makes a different species.

## Animals in the world

An animal lives on its entity. The plugin takes it up when the chunk loads, and saves it when the chunk unloads, when
the server stops and every [`storage.flush`](config.md) in between. Only the time an animal spends loaded counts as
its own. The body of an animal never turns into another mob (lightning on a pig, shearing a mooshroom).

## Game time

The plugin counts the ticks the server has run and keeps the count in `plugins/MAnimals/data/game-time`, so game time
does not start over after a restart. Do not delete or edit the file.
