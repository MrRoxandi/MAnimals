# Feeding

An animal eats the food of its ration: from a hand, from the ground, or the grass it grazes. Eating raises its hunger
and its weight (R-PRD-01, R-PRD-02).

## The ration

The ration is the `diet` of the `hunger` need of a species:

```yaml
needs:
  hunger: { decay: 3/h, diet: ['#herbivore'], favorite: minecraft:hay_block }
```

Every entry is a ration of [`tags/diet.yml`](../configuration/tags.md#rations); the built-in ones are `grain`, `seeds`,
`meat`, `fish`, `nectar`, `herbivore` and `carnivore`. An item belongs to a ration through the item tags of
`tags/items.yml` and any installed item provider, so the same table works for vanilla wheat and for a custom crop. A
need without a diet has no food, and nothing eats it.

`favorite` names an item (`minecraft:hay_block`) or a ration (`grain`). It feeds like any other food and also raises
the emotion `excitement`, which the built-in `base/animal` behavior does with a trigger on `fed{favorite=true}`.

## Quality

Food has a quality from 1 to 5. A food of quality 3 gives the written amounts; 1 gives a third and 5 gives five thirds
of them. Both the hunger it restores and the weight it adds are multiplied:

| Quality | 1 | 2 | 3 | 4 | 5 |
| --- | --- | --- | --- | --- | --- |
| Multiplier | ⅓ | ⅔ | ×1 | 4⁄3 | 5⁄3 |

A food item may carry its own quality in the item data key `manimals:quality` (a whole number from 1 to 5), which the
products of a later version write; a plain item takes `feeding.item_quality`. A mouthful of grass takes
`feeding.grass_quality`. The amounts and the search radius are in the [`feeding` section of
config.yml](../configuration/config.md).

## How an animal eats

- **From a hand.** Right-click an animal with a food of its ration. One item is used, the hunger and the weight rise,
  and the behavior gets `fed{item, quality, favorite}`. Vanilla does not breed the animal with that click.
- **From the ground.** The `eat` goal walks to the nearest dropped item of the ration and eats one; the item is gone.
  The built-in `seek_food` state of `base/animal` runs it, and a behavior may use `goal: eat{r=8}` or the `eat`
  mechanic itself. Without a dropped item the goal walks to the nearest feeder of a [station](stations.md) and eats
  one item out of its inventory.
- **Grass.** The `grazer` template turns the `grass_block` it grazes into `dirt` (`graze_to`) once per visit and feeds
  by the quality of the grass.
- **Crops.** With the [CustomCrops bridge](crops.md) the `eat_crop` mechanic eats a ripe planting at its target; the
  items of CustomCrops are food through the item tags with or without the bridge.

```yaml
# behaviors/grazer.yml
graze:
  goal: graze{blocks=${graze_on}, to=${graze_to}}
```

A behavior reacts to eating with the `fed` event, for example `on: fed{favorite=true}`; see
[Behavior](behavior.md#events).
