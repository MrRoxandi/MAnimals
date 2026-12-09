# Products

A farm animal gives products (R-PRD-03): eggs in a nest, milk with a bucket, wool with shears, manure in a stall. A
product has a quality from 1 to 5 and is written onto its item with the data of the animal (R-PRD-04).

## When a product comes

- A **timer product** comes every `every` game ticks while the animal lives and its chunk is loaded. A catch-up after
  an unload gives every product the ticks would have given, so a day away from the chunk gives a day of eggs.
- An **action product** (milking, shearing) comes at most once per cooldown. An action during the cooldown gives
  nothing.

## Quality

The quality is computed when the product comes, from the inputs of the animal (R-PRD-03):

| Input | Where it comes from | Default weight |
| --- | --- | --- |
| Satisfaction | average of all needs over the period since the last product | 0.5 |
| Comfort | satisfaction of the `comfort` need at that moment | 0.3 |
| Yield | position of the `yield` gene within the species bounds | 0.2 |
| Age | share of the prime age; an old animal scales its products down | multiplier |

The score is the weighted sum of the inputs, kept in 0…1, and the quality is `1 + round(score × 4)`: everything
at its best gives 5, nothing gives 1. An animal with a satisfaction of 40 and everything else middling gives 3.

## Event

A product is sent to the behavior of the animal as the event `product`, with the arguments:

| Argument | Meaning |
| --- | --- |
| `product` | the product id of the species, such as `egg` |
| `quality` | 1…5 |
| `station` | where the product goes, such as `nest`; absent for none |

Nothing puts the item into the station yet: the event is the hand-over to the behavior. Writing the item data (R-PRD-04) is not wired either; the format is in the module.

## Limits of this version

The products of a species are not in its configuration yet, so no animal gives products on a server of this
version. The quality, the timers, the cooldowns and the item data are tested; the wiring to the content, the
actions with buckets and shears, the wool growth and the persistence of the timers across restarts follow
in later versions.
