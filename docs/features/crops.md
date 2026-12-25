# Crops: the CustomCrops bridge

An animal can eat the plantings of CustomCrops, feed them its manure and till the ground for them. The bridge is
optional: it is added only when CustomCrops is installed. To turn it off,
set `enabled: false` in `modules/bridge-customcrops.yaml` and restart.

The cow examples below require the [optional `cow.yml`](../configuration/species.md#optional-species).

## Crops as food without the bridge

The items of CustomCrops are items of CraftEngine, so the crops are food through the ordinary item tags, without this
bridge:

```yaml
# tags/items.yml
crops: [ craftengine:tomato, craftengine:cucumber ]

# tags/diet.yml
vegetables: [ crops ]

# species/cow.yml
needs:
  hunger: { diet: ['#herbivore', '#vegetables'] }
```

A mouthful from a hand, from the ground or from a feeder needs nothing else; see [Feeding](feeding.md).

## The words of the bridge

With CustomCrops installed, a behavior reaches its plantings with one targeter and three mechanics:

| Word | What it does |
| --- | --- |
| `@crop{r, ripe}` | The nearest planting within `r` blocks; `ripe=true` (the default) asks for a planting in its last stage, `ripe=false` for one that still grows |
| `eat_crop` | Eats the ripe planting at the target: the planting is broken as CustomCrops breaks it for a non-player, the animal is fed by `feeding.grass_quality`, and its behavior gets `fed{item, quality, favorite}` |
| `fertilize` | Gives the planting at the target one growth point of CustomCrops, as a mouthful of manure does; a ripe planting takes none |
| `till` | Turns the `dirt`, `grass_block`, `podzol`, `coarse_dirt` or `rooted_dirt` at the target into `farmland` |

```yaml
# a cow that eats ripe tomatoes of the farm and tills the ground around it
triggers:
  - { on: need_low{need=hunger}, do: [ "eat_crop @crop{r=6}" ] }
  - { on: idle, do: [ "till @block{type=dirt, r=4}" ] }
```

Without CustomCrops the words are not registered: the content loads with the warning `MA-CFG-030` ("needs the plugin
CustomCrops") and the action is skipped. A missing planting, an unripe one and a planting that takes no fertilizer are
skipped without a warning, like an empty targeter.

The planting is searched in the loaded chunks around the animal, from the world data of the plugin, so no block of
the world is scanned and no chunk is loaded by the search.
