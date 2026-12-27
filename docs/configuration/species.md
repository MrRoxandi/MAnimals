# Species and breeds

Only `cat` (vanilla `CAT` body with custom behavior) and `pigeon` load by default.

For an owned companion, follow the [starter cat instructions](../features/companions.md#first-cat).
For a `legacy` animal, run `/ma spawn cat`. The cat watches its surroundings, naps under cover during the day,
and runs at night. A startled cat hisses and flees, even if told to sit. Offer raw salmon
to [tame it](../features/taming.md); raw cod is also a snack. A social cat visits its
owner and purrs. Build trust to unlock [pet commands](../features/pet-commands.md).
`sit` keeps the cat in place. No custom cat model or roleplay setting is needed.

For pigeons, install the [four models](../features/models.md) and try `/ma spawn pigeon rock`
or `/ma spawn pigeon fantail`. Drop grain nearby to watch them forage. Both starter species
use `decay: 0/h` for hunger, so feeding is optional.

## Optional species

With the server stopped, copy the files you need from [the optional examples](../examples/optional/species/)
into `plugins/MAnimals/species/`: `chicken.yml`, `cow.yml`, `dog.yml`, `drake.yml`, `duck.yml`,
`goat.yml`, `horse.yml` or `sheep.yml`. **Do this before upgrading** if you use these species.
Keep existing custom files. All abstract templates, tags and behaviors remain available.
Start the server and run `/ma validate`.

## Defining a species

One species is one file in `plugins/MAnimals/species/`. The path is its id: `species/horse.yml` is `manimals:horse`,
`species/fantasy/griffin.yml` is `manimals:fantasy/griffin`. A species may take values from `templates/` with
`extends`.

```yaml
name: '<white>Horse'
body: { type: HORSE, movement: ground }
modules: [manimals:needs, manimals:riding]
tags: ['#prey']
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

The plugin reads these keys now; it draws [models](../features/models.md), ages an animal through its
[stages](#stages-and-growth) and uses its [breeds](#breeds).

| Key | Meaning |
| --- | --- |
| `body.type` | Required. A mob such as `HORSE` or `CHICKEN`, or `carrier`. `ARMOR_STAND` and other non-mobs are an error. |
| `body.hitbox` | `{ width, height }` in blocks, required for `carrier`; see [Carrier bodies](#carrier-bodies). |
| `body.remove_goals` | Vanilla AI goals taken from the body, replacing the default list; see [Vanilla AI](#vanilla-ai). |
| `body.movement` | Required: `ground`, `flying`, `water`, `amphibious` or `hover`. |
| `model.stages.<name>` | `model`, `item`, `scale` (default 1), `duration`, `rideable`; see [Stages and growth](#stages-and-growth). |
| `model.animations` | Names of the model mapped to standard names; `fallback` maps a standard name to another. See [Animations](../features/models.md#animations). |
| `stages.<name>.behavior` | `add_templates: [templates…]` added to the behavior of the species while the animal is in that stage. |
| `growth` | `feed_bonus` and `max_bonus_per_day`: how a delicacy shortens the growth of a young animal. |
| `aging` | `productivity`, `speed` and `fertility`: the shares an `old` animal keeps of them, 1 being no change. |
| `modules` | Legacy metadata. A name without `:` belongs to `manimals`. This list does not filter dispatch. Choose an [individual profile](profiles.md) to limit mechanics. |
| `tags` | Tags of the species, for example `['#prey']`. |
| `genes.<name>` | Either `min` and `max` (numbers, or durations) with an optional `mutation`, or `alleles` with a `dominance` order that lists each allele. Names use `a-z`, `0-9`, `_`, `-`, `.`. A numeric gene may set `sd`, the spread of a wild roll around the mean of a breed. |
| `traits.<name>` | `chance` from 0 to 1 (or a percentage) of the trait at birth; `active`, `cost` and `cooldown` are accepted and reserved for later versions. See [Genetics](../features/genetics.md). |
| `personality.<axis>` | The mean of a character axis from 0 to 1; see [Character](#character). |
| `breeds` | Breed names, or a map of breeds. |
| `cosmetic_slots.<name>` | `order` (default 0), `bone` or `bones`, `max` (default 1). |
| `max_attached` | The most separate models attached at once. |
| `drops` | The own loot of the species: `entries` of `item`, `amount`, `chance` and `causes`, and `diseased_mult`; see [Death and drops](../features/death.md). |
| `death_loot` | The table of RoseLoot, `roseloot:<table>`, used instead of `drops` when the plugin is installed. |
| `products` | What the animal gives, by a timer or by a tool: `item`, `amount`, `every`, `tool`, `cooldown`, `station`, `consume_tool`; see [Products](../features/products.md). |

A new animal gets every gene at random, evenly between the bounds of its species, unless its breed sets a mean and
the gene sets `sd`: then the roll follows `normal(mean, sd)` and stays inside the bounds. If you narrow the bounds
later, animals outside them are treated as being at the nearest bound; what is saved on them is not rewritten. A gene
you add later is rolled for the existing animals the next time they are loaded or the content is reloaded.

The gene `size` scales the model of the animal on top of the scale of its stage, by 0.85 to 1.15 times. The other
genes are read by the modules and by conditions: `yield` changes the quality of the products, `speed`, `jump` and
`stamina` are read where their systems need them. See [Genetics](../features/genetics.md).

## Tag format

Use `config-version: 2` and quote tags such as `'#prey'` in `tags` and `needs.<name>.diet`.
In unversioned files and `config-version: 1`, MAnimals converts bare names in these lists
before merging species and templates. Validation is read-only. A successful load writes the quoted tags and
version back to server files, preserving comments and [backing up originals](config.md).

## Stages and growth

An animal lives through the stages its species declares under `model.stages`, in the order of the file: usually
`egg` → `baby` → `juvenile` → `adult` → `old`. A species may skip a stage. `duration` is how long the animal stays in
it; the last stage and a stage without a duration do not end, so an animal that is `old` stays there. Durations are
game time: `d` is a real day, `gd` a Minecraft day.

```yaml
model:
  stages:
    baby:  { model: chick, scale: 0.5, duration: 2d }
    adult: { model: chicken, duration: 40d }
    old:   { model: chicken_old }
stages:
  baby: { behavior: { add_templates: [young] } }
growth: { feed_bonus: 10m, max_bonus_per_day: 1h }
aging: { productivity: 0.5, speed: 0.8, fertility: 0.4 }
```

- A spawned animal starts in `adult`; a species without that stage starts in its last stage that has a model.
- While a stage lasts, the model grows smoothly from the `scale` of the stage to the scale of the next one. A scale
  of zero or less is a configuration error.
- `rideable` says that the stage may carry a rider. Without it only `adult` may, for every species.
- `growth.feed_bonus` is how much game time one favourite mouthful adds to the age of an animal that has not grown up
  yet; `growth.max_bonus_per_day` is the most a day of delicacies adds. Both are off without `growth`.
- `aging` scales what an `old` animal gives: its timed products (`productivity`, 0 turns them off) and, for the
  systems that read it, its speed and fertility. A share over 1 is allowed.
- An animal that changes a stage gets the event `stage_change` with `from` and `stage`. `/ma inspect` shows the stage
  and the ticks lived in it.
- `stages.<name>.behavior.add_templates` compiles a behavior of its own for that stage, with those templates after
  the `extends` of the species; the other stages run the behavior of the species. See
  [Behavior](../features/behavior.md#templates).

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
[model](../features/models.md). Configure the [client pack](../features/models.md#client-pack)
before creating carriers. Existing carriers stay hidden from viewers without that pack.

Changing `body.type` of a species affects only newly spawned animals.

## Breeds

A breed can be declared in the species file or in its own file `breeds/<species>/<breed>.yml`; both are merged and
the file wins. A breed may set a display name and the mean of numeric genes, inside the bounds of the species:

```yaml
# breeds/horse/arab.yml
name: Arabian
genes:
  speed: { mean: 0.3 }
model:
  stages:
    adult: { model: arab, scale: 0.9 }   # the model, the item and the scale of one stage
  animations: { peck: feather_peck }     # added to the animations of the species
```

The mean moves newly spawned animals of the breed only when the gene of the species sets `sd`; without it the roll
stays even between the bounds and the mean gives the warning `MA-CFG-023`. The look of a breed is the look of its
species, then the look of the breed's stage (its `model`, `item` and `scale`), then the look of the breed itself (its
animations and their fallbacks). A breed has no cosmetic slots of its own. A `.bbmodel` of a breed passes the same
checks as one of the species: its animations are what a behavior may play, and the bones tagged `part#` are hidden
parts.

## Death and drops

An animal drops the `drops:` table of its species, or the `death_loot:` table of RoseLoot when that plugin is there;
without either it keeps the vanilla drops of its body. The reason of every death is recorded. See
[Death and drops](../features/death.md).

## Removing a species
When a species disappears, its animals freeze and the server logs a warning. Their simulation stops, but the
vanilla bodies stay in the world (carriers stay invisible). Surviving animals keep their data across chunk unloads.
Restore the species under the same file name and run `/ma reload`, or re-enable its [pack](packs.md), to resume them.

Frozen animals can still die. A cancelled death leaves the animal, its owner and its cargo intact. A confirmed
death drops saved bag contents once and records the death when the health module and journal are available.
Ordinary animals leave the owner's list. If the death policy for a [companion](../features/companions.md#status-and-safety)
cannot be read, its record stays `PENDING` and retains its owner and slot. Check the logged animal ID before
intervening. Without a species there is no custom loot: vanilla bodies keep their
usual drops. Carrier pig drops and experience are suppressed if the death is uncancelled at `HIGHEST`.
If another listener later reinstates a cancelled death, MAnimals finalizes the death at `MONITOR`
without changing loot there. Restoring the species cannot revive a dead animal.

## Animals in the world

An animal lives on its entity. The plugin takes it up when the chunk loads, and saves it when the chunk unloads, when
the server stops and every [`storage.flush`](config.md) in between. Only the time an animal spends loaded counts as
its own. The body of an animal never turns into another mob (lightning on a pig, shearing a mooshroom).

## Game time

The plugin counts the ticks the server has run and keeps the count in `plugins/MAnimals/data/game-time`, so game time
does not start over after a restart. Do not delete or edit the file.
