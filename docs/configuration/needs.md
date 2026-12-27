# Needs and realism presets

An animal can track five needs: `hunger`, `thirst`, `energy`, `social` and `comfort`. Every need is a satisfaction
from 0 (critical) to 100 (fully satisfied). Hunger, thirst and energy are the ones the built-in species use; `social`
and `comfort` work the same way for a species that declares them.

## What a species declares

The `needs` section of a species (or of a template it extends) lists the needs it has:

```yaml
needs:
  hunger: { decay: 4/h, low: 30, critical: 10, diet: ['#herbivore'], favorite: minecraft:hay_block }
  thirst: { decay: 6/h }
  energy: { decay: 3/h }
```

- `decay` is the satisfaction lost per real hour (any duration works, e.g. `30m` or `2/h`). Without it the need
  falls at the built-in speed of that need.
- `low` and `critical` are the satisfactions of the two events (30 and 10 by default). `critical` must be lower
  than `low`.
- `diet` is the ration of the animal: a list of names from [`tags/diet.yml`](tags.md#rations). An item feeds the
  animal when it belongs to any of them, through any item provider. A need without a diet has no food.
- `favorite` is the favourite food: an item such as `minecraft:hay_block` or a ration name. It gives the same
  satisfaction as any other food and also the emotion `excitement`; see [Feeding](../features/feeding.md).

The multiplier of activity, the season and the realism preset applies on top of `decay`, so the content can be
written for a normal day and a preset changes how harsh the world is.

A need may also fall faster or slower in a season of [RealisticSeasons](../features/seasons.md); a season without an entry is 1,
and without the plugin the field is ignored with the warning `MA-CFG-031`:

```yaml
needs:
  hunger: { decay: 4/h, seasons: { winter: 1.5, summer: 0.8 } }
```

## What the behavior sees

- `need(hunger)` is how *sharp* a need is: `0` is fully satisfied and `1` is critical. A need the species does not
  track counts as satisfied, so old conditions keep working.
- The behavior receives `need_low{need}`, `need_critical{need}` when a need falls below its threshold. The event
  repeats only after the need rose above the threshold by 5 again, so a stable need does not repeat it every tick.
- The `need` mechanic changes a need: `need{type=hunger, add=15}` (eating) or `need{type=energy, add=-5}`
  (exhaustion).

Hunger at zero loses weight; at the lowest weight the animal takes damage, and without water it takes more. The
cause of the damage is `starvation` or `dehydration`, and a death is written to the server log with it.

## Presets

`config.yml` picks the preset, and `presets/<id>.yml` can be placed in `plugins/MAnimals/` to override the values
that ship with the plugin:

```yaml
needs:
  preset: medium
  activity:
    walk_speed: 0.02
    walk: 1.5
    run_speed: 0.15
    run: 3.0
  weight:
    loss: 0.2        # of the best weight per day at zero hunger
    minimum: 0.5
  starvation: 1.0    # health per hour at the lowest weight
  thirst: 2.0        # health per hour without water
```

```yaml
# presets/hardcore.yml
decay: 2.0    # every need falls twice as fast
damage: 2.0   # hunger and thirst hurt twice as much
disease: 2.0  # reserved for the disease rules of a later version
```

The three presets are `light` (half speed), `medium` (the content as written) and `hardcore` (double). A preset
only changes multipliers, never the content of a species.

## Unload and reload

The animal saves its need values and weight. A compatible content reload keeps threshold
history and fractional damage in memory. Unload, freeze and restart discard these two
temporary values. On the first turn after activation, the saved satisfaction sets the
initial thresholds: a need already below a threshold sends no repeat warning. Damage
below one health point starts accumulating again from zero.
