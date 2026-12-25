# Death and drops

An animal dies like a vanilla mob: its health reaches zero. MAnimals keeps the reason of every death, hands it to
other plugins as `AnimalDeathEvent`, and chooses the loot: the `drops:` table of its species, the table of a loot
plugin such as RoseLoot, or the vanilla drops.

## The reason of a death

The reason is recorded with the animal and published in `AnimalDeathEvent` before the loot is rolled:

| Cause | When |
| --- | --- |
| `starvation` | The hunger of the animal reached zero and its health ran out (see [needs](../configuration/needs.md)). |
| `dehydration` | The thirst of the animal reached zero and its health ran out. |
| `disease:<id>` | A disease killed it; the id is the disease, such as `disease:flu`. |
| `old_age` | Its life span ran out. |
| `predator` | Another mob killed it, a wolf included. |
| `player` | A player killed it, with a weapon or a projectile. |
| `environment` | Fire, lava, a fall, drowning, an explosion and the rest of the world. |
| `other` | A death without a visible damage. |

A hit of a module that brings the health to zero names its own cause, so hunger and thirst are reported as such even
though the body takes vanilla damage. A hit that does not kill does not decide the reason of a later death.

Other plugins may listen to `AnimalDeathEvent` and read the animal, the cause, the killer and the place. The event
cannot be cancelled: the animal is already dead.

## The own drops

A species describes its loot with `drops:`. A server without a loot plugin always gets this table.

```yaml
drops:
  diseased_mult: 0.5
  entries:
    - { item: minecraft:chicken, amount: 1..1, causes: [player, predator] }
    - { item: minecraft:feather, amount: 1..3, chance: 0.6 }
```

| Key | Meaning |
| --- | --- |
| `entries[].item` | The item, `provider:id`; `minecraft:` is the vanilla game. |
| `entries[].amount` | How many are rolled, both ends included. Default `1..1`. |
| `entries[].chance` | The share of a healthy animal that drops it, from 0 to 1 or a percent. Default `1`. |
| `entries[].causes` | The death causes it drops for; without it, every cause. |
| `diseased_mult` | The share of the amount that a carcass of a disease gives. Default `1`. |

The weight of the animal matters: the chance of every entry is multiplied by its weight as a share of the best weight
of the species, so a starving animal drops less often. A carcass of a disease gives `diseased_mult` of the amount, at
least one item of every entry.

The table replaces the vanilla drops of the body. A species without `drops:` and without `death_loot:` keeps them; a
`carrier` body drops nothing.

## RoseLoot

Install RoseLoot and MAnimals uses its loot tables. To turn the bridge off,
set `enabled: false` in `modules/bridge-roseloot.yaml` and restart.

A species names a table with `death_loot:` instead of `drops:`; the table wins over the own drops when RoseLoot has
it:

```yaml
death_loot: roseloot:chicken
```

Without RoseLoot the `death_loot` line is reported once at load and does nothing, so the own `drops:` of the species
stay in use. A table of RoseLoot may read the animal as a placeholder:

| Placeholder | Value |
| --- | --- |
| `%manimals_species%` | The species, such as `manimals:chicken`. |
| `%manimals_breed%` | The breed, or nothing for an animal without one. |
| `%manimals_weight%` | The weight as a share 0…1 of the best weight of the species. |
| `%manimals_cause%` | The reason of the death, such as `player`. |
| `%manimals_quality%` | The quality of its products, when a products module keeps one. |

The table is rolled by MAnimals at the place of the body; the vanilla drops of the body are removed.
