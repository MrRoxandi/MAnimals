# Animal health

## Lifespan

Give a species a duration-valued `lifespan` gene and set `aging.death_window` to enable death from old age.
Each animal dies at a different point in the window after its lifespan expires. The point is stable across
restarts, and the life journal records `old_age` as the cause.

```yaml
genes:
  lifespan: {min: 30gd, max: 60gd}
aging:
  death_window: 2gd
```

## Diseases and treatment

Define diseases on the species that can get them. `daily_risk` is the base chance per game day. Each optional
risk multiplier takes effect at its threshold. An `immunity` gene, if present, overrides the disease's base
immunity. `immunity_penalty` weakens immunity according to the stored pedigree. Weather from a season provider
only matters when the disease names the corresponding season.

```yaml
diseases:
  hoof_rot:
    daily_risk: 0.02
    immunity: 0.25
    immunity_penalty: 1
    risk:
      crowd_radius: 5
      crowd_limit: 4
      crowding: 2
      dirty_above: 0.5
      dirt: 3
      hungry_below: 40
      hunger: 2
      seasons: {winter: 2}
    contagion: {interval: 20s, radius: 4, chance: 0.15}
    symptoms: {interval: 5m, damage: 1}
    cure: {item: "minecraft:honey_bottle", chance: 0.5, vet_mult: 2}
```

`contagion` affects nearby animals of the same species. Right-click a sick animal with its medicine.
A treatment consumes one item unless the player is in creative mode. The `manimals.vet` permission grants the
cure multiplier and shows the exact diagnosis on the animal card. Successful cures and infections are recorded
in the life journal. Choose a medicine that is not already a food or product interaction for that species.

To make sickness visible, add `sick` to the species' behavior templates. It alternates the `limp` and `lie_idle`
animations while the animal is ill. It reacts to `signal:sick` and returns to idle on `signal:cured`.
