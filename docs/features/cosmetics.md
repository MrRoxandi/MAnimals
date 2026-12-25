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

- `part` shows the hidden bone `part#<slot>/<variant>` of the model, including size suffixes
  such as `part#saddle/leather@large` for `part: saddle/leather`;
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

## Using the card

Open the animal card and select **Cosmetics**. Pick up a stack, then click or drag onto the matching slot.
An empty cursor takes the top layer off. Leave a free storage slot for the returned item. Newly equipped
items retain their name, dye and other metadata. Older saves only stored the item ID and optional color.
For an existing `menus/card/index.yml`, add a free button under `buttons`, for example:

```yaml
30: {item: SADDLE, title: "@gui.card.tab.cosmetics", action: cosmetics}
```

## Effects and fitting

```yaml
stats: { armor: 4 }
animations: { run: bow_flutter }
sounds: { walk: minecraft:block.bell.use }
variants:
  "farm:red": { model: cosmetics/red_bow }
  "42": { model: cosmetics/blue_bow }
fits:
  large: { offset: [0, 0.1, 0], scale: 1.2 }
```

Armor bonuses stack. Sounds play when the model enters a state. Higher `order` layers take precedence
for animations. For attachments, the item model key takes priority over numeric custom model data and
the configured item variant. Omit `bone` to use the next bone in the species slot's `bones` list.

With the [optional horse](../configuration/species.md#optional-species) installed,
use `/ma cosmetic tune bow horse 0 0.1 0 1.2` (item, species, X, Y, Z, scale) with
`manimals.admin.cosmetic`. Adjustments are saved in `data/cosmetic-fits.properties`. Run `/ma reload`
to apply. A size-specific fit takes precedence. `/ma validate` shows one row per species and item:
`+` matches, `-` no slot or render, `?` model unavailable for checking, `!` missing bones.
