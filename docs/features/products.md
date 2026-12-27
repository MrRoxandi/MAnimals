# Products

A farm animal gives products: eggs in a nest, milk with a bucket, wool with shears, manure in a stall. A
product has a quality from 1 to 5 and is written onto its item with the data of the animal.

## When a product comes

- A **timer product** comes every `every` game ticks while the animal lives and its chunk is loaded. A catch-up after
  an unload gives every product the ticks would have given, so a day away from the chunk gives a day of eggs.
- An **action product** (milking, shearing) comes at most once per cooldown. An action during the cooldown gives
  nothing.

When a dismissed companion returns, timer products drop only after placement succeeds. A cancelled
placement leaves the interval available for the next attempt. Milking and shearing pause while
the animal is being stored in a saddle. Recovery after death preserves the remaining cooldown.

## Quality

The quality is computed when the product comes, from the inputs of the animal:

| Input | Where it comes from | Default weight |
| --- | --- | --- |
| Satisfaction | average of all needs over the period since the last product | 0.5 |
| Comfort | satisfaction of the `comfort` need at that moment | 0.3 |
| Yield | position of the `yield` gene within the species bounds | 0.2 |
| Age | share of the prime age; an old animal scales its products down | multiplier |

The score is the weighted sum of the inputs, kept in 0…1, and the quality is `1 + round(score × 4)`: everything
at its best gives 5, nothing gives 1. An animal with a satisfaction of 40 and everything else middling gives 3.

## In the species file

The `products:` section of a species names every product by a key:

```yaml
products:
  egg:  { item: craftengine:farm:egg, every: 1gd, station: nest }
  milk: { item: minecraft:milk_bucket, tool: minecraft:bucket, cooldown: 1gd, consume_tool: true }
  wool: { item: minecraft:white_wool, amount: 1..3, tool: minecraft:shears, cooldown: 3gd }
```

| Key | Meaning |
| --- | --- |
| `item` | Required. The item that is given, `provider:id`. A product whose provider plugin is not installed is switched off with a warning; the other products stay. |
| `amount` | How many items one product gives, one or more. Default `1`. |
| `every` | A timer product: it comes this often while the animal lives. |
| `tool` | An action product: the item in the hand of a player who right-clicks the animal. |
| `cooldown` | The shortest time between two products of this key. Default none; a timer product waits `every` anyway. |
| `station` | The [station](stations.md) type where a timer product lands, such as `nest`; without a station, or when none is near, it lands at the animal. |
| `consume_tool` | The action takes one tool from the hand of a player who is not in creative mode. Default `false`. |
| `chance`, `from`, `scales_with` | Read and kept, but not used yet. |

Feeding comes first: a click with food feeds the animal and gives no product. A click with a tool that the species has
a product for is the animal's even when the cooldown is not over, so the game does not milk it a second time.

## The item

The item carries the data of the animal as keys of the `manimals` namespace on the item: `quality` (a
number, which feeding reads when the item is eaten), `v` (the format, `1`), `product`, `species` and `farm`, as
texts. The farm is the name of the world the animal lives in until animals have owners.

## Wool and manure

Wool grows back by the cooldown of the shearing: a shorn sheep gives wool again after `cooldown`. Manure is a timer
product with `station: stall`; it lands at the stall of the animal.

## Event

A product is also sent to the behavior of the animal as the event `product`, with the arguments:

| Argument | Meaning |
| --- | --- |
| `product` | the key in `products:`, such as `egg` |
| `quality` | 1…5 |
| `station` | the station type of the product; absent for none |

## Limits of this version

- On save, transfer, unload, freeze or orderly shutdown, the animal saves timer progress, elapsed
  cooldown and average satisfaction. A changed timer period restarts that timer.
  Existing animals without a saved product section start with fresh timers.
- The age of an animal does not reach the quality yet, so every animal counts as a prime-age one; the `yield` gene
  does (its place within the bounds of the species).
- The formula of the quality and its weights are fixed in the plugin.
- Not checked on a server with a player: milking and shearing in the world.
