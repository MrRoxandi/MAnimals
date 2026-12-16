# Cosmetics

Saddles, armor, hats and bows are put on an animal with `/animals equip <animal>` (the item is in your main hand) and
taken off with `/animals unequip <animal> <slot>`. Only a player who may `manage` the animal changes what it wears.

A cosmetic is a file in `cosmetics/` (see `docs/examples/cosmetics/`):

```yaml
items: [minecraft:saddle]            # or a map: item -> { variant: name }
slot: saddle
render:
  templates: { ungulate: { mode: part, part: saddle/leather } }
  species:   { camel: { mode: part, part: saddle/camel } }
  default: ~                          # ~ means "cannot be worn"
variants:
  color: { from: item_dye, tint: [strap, seat] }
hides: [mane_back]
enables: [riding]
conflicts: [armor]
requires: { stage: adult }
```

The render is looked for in the skin of the animal, then its species, then the templates of the species (nearest
first) and then `default`; the first level that names the species wins and a `~` stops the search. Modes:

- `part` shows the hidden bone `part#<slot>/<variant>` of the model;
- `attach` hangs a separate model on a bone (`cos#…`); with `size_from_bone: true` the model `<model>_small`,
  `_medium` or `_large` that the size of the bone asks for is used, else the nearest smaller one, then a larger one;
- `composite` is a list of `pieces`.

BetterModel looks up `farm:cosmetics/bow` as `bow`. Use unique file names across folders and packs.
For `attach`, put the visible cubes on one bone in the accessory model and a transparent textured cube on
the animal's `cos#` bone. Set rotation in the accessory model; `fit` applies only offset and scale.

An item is refused when there is no render, the model lacks the bone, the animal is of the wrong stage, the species has
no such slot or it is full, something conflicts, or the species' `max_attached` is reached. A dyed leather item tints
the bones of its variant. `hides` hides the `hide#<group>` bones while the item is worn; `enables` is read by riding
and harness modules. A cosmetic with no render at all is the error `MA-COS-001`.

Not done yet: effects on stats, sounds and animations of a worn item, the card tab with drag and drop, `/ma cosmetic
tune` and the species × item matrix of `/ma validate`.
