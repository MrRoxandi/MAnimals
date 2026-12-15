# Skins

A skin changes the whole look of an animal: another model per stage, with the same tag bones (`cos#`, `part#`,
`seat#`). Genes and character stay. Everything worn stays on when the skin changes; a skin may draw an item its own
way (`cosmetics:`), which comes first in the render lookup of cosmetics.

```yaml
skins:
  available:                       # a list of ids, or a map with a look for each
    ghost:
      name: Ghost
      stages: { adult: { model: horse_ghost, scale: 1.0 } }
      cosmetics:
        saddle: { mode: part, part: saddle/ghost }
        bow: ~                     # cannot be worn on this skin
  rare:
    ghost: { chance: 0.02 }        # a newborn may get it
    cremello: { gene: color=cc }   # a newborn with these alleles gets it (add `chance` to make it a roll)
```

`/animals skin <animal>` lists the skins you may use, `/animals skin <animal> <skin>` puts one on and `none` takes it
off. A skin is yours when you own it for the species (any animal of it), when the animal owns it (it goes with the
animal when it is sold) or when a `SkinProvider` of another plugin says so. API: `MAnimals.skins()` gives `Skins` with
`grant(player, species, skin)`, `grant(animal, skin)` and `addProvider`.

A skin is refused when its model lacks a tag bone of the model the animal wears now (`MA-COS-020`).

Not done yet: texture-only skins, `default`/`owner_bound` (read, not used), a change at a stable or in the card tab.
