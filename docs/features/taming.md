# Taming and trust

A species lists the ways it can be tamed in `taming`:

```yaml
needs:
  hunger: {favorite: "minecraft:wheat"}
taming: [feeding, breaking]
```

| Method | How it works |
|--------|--------------|
| `feeding` | Right-click a wild animal with its favourite food (`needs.hunger.favorite`, an item such as `minecraft:wheat`). The chance is `taming.feeding.base × (0.5 + docility) × (0.5 + hunger)`, never above `taming.feeding.max`; a hungrier animal is easier to win. The food is eaten as usual. |
| `breaking` | Right-click with an empty hand again and again, each time within `taming.breaking.window` seconds of the last. The number of holds is `taming.breaking.difficulty × (1.5 − docility)`, rounded up. |
| `imprinting` | A hatchling imprints on the nearest player (see [reproduction](reproduction.md)) and becomes theirs. |
| `capture` | For addons and items: `Taming.capture` with a tool chance. The chance is `base × (1 − health share)`. |
| `purchase` | For shops: after taking the money, call `Taming.tame(animal, player, "purchase")`. |

## Trust

A tamed animal has trust from 0 to 100. It grows when the owner offers the favourite food (once per
`taming.trust.treat_cooldown` hours, so it cannot be farmed). It falls when the animal is hungry, when the owner hits
it, and when the owner stays away longer than `taming.trust.absence_grace` days.

An animal whose trust is below `taming.trust.flee_threshold` and which is hungry or was hit within the last day may run
away once a day with chance `taming.trust.flee_chance`. It becomes wild again and keeps its genes and journal.

## Configuration

```yaml
taming:
  feeding: {base: 0.25, max: 0.9}
  breaking: {difficulty: 3, window: 5}   # window in seconds
  trust:
    start: 10              # trust of a newly tamed animal
    treat_gain: 2
    treat_cooldown: 6      # game hours
    hit_penalty: 10
    absence_grace: 3       # game days
    absence_decay: 5       # trust per game day after the grace
    hunger_below: 30       # satisfaction under which hunger lowers trust
    hunger_decay: 3        # trust per game day
    flee_threshold: 15
    flee_chance: 0.1       # per game day
```

## For addon authors

`MAnimals.taming()` gives the `Taming` service. `AnimalTameEvent` can be cancelled; `AnimalBondChangeEvent` reports
every change of trust and its reason.
