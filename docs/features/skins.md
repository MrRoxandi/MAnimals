# Skins

A skin changes the whole look of an animal: another model per stage, with the same tag bones (`cos#`, `part#`,
`seat#`). Genes and character stay. Everything worn stays on when the skin changes; a skin may draw an item its own
way (`cosmetics:`), which comes first in the render lookup of cosmetics.

A skin's top-level `model` applies to every stage unless that stage supplies another model.
Overriding only `scale` preserves the common model. Keep the tag bones of each applicable breed
and natural variant, including passenger places.

```yaml
skins:
  default: by_breed
  owner_bound: true
  available:                       # a list of ids, or a map with a look for each
    winter:
      stages: { adult: { textures: horse_winter } }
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

The **Skins** page in the animal card offers the same choices, including the original appearance.
For an existing `menus/card/index.yml`, add `32: {item: LEATHER, title: "@gui.card.tab.skins", action: "open:card/skins"}`
under `buttons` using a free slot.

`default` gives the animal a skin on its first roll if it did not get a rare one. Use a skin id or `by_breed`
to match the breed id. Without a match it keeps its breed look. `owner_bound: true` restricts changes to the
animal's owner, even when another player has management rights.

For `textures`, export a copy of the stage model with different textures under a distinct BetterModel name.
Keep the geometry and bone names identical. The adapter takes the baked items of matching bones from that
copy and keeps the original skeleton and animations. Omitted bones keep their original items.
With BetterModel loaded, `/ma validate` reports missing texture sets and missing cosmetic or seat tags as
`MA-COS-020`. Switching to a model that lacks required tags is refused.
