# The farm

Install the [optional species](../configuration/species.md#optional-species) you want from the table below.
For example, copy `cow.yml` into `plugins/MAnimals/species/` to enable dairy cows.

| Species | Gives | How |
| --- | --- | --- |
| `chicken` | an egg a game day | into a `nest` station near it, else at its feet |
| `duck` | an egg a game day | the same as the chicken (a vanilla egg until a content pack has a duck egg) |
| `cow` | a bucket of milk, once a game day | right-click with a bucket |
| `goat` | a bucket of milk, once a game day | right-click with a bucket |
| `sheep` | 1 to 3 wool, once in three game days | right-click with shears; the wool grows back by the cooldown |

Every species has breeds (`chicken/leghorn`, `cow/holstein`, …) that move the mean of the `yield` gene; a breed does
not change the look of the animal yet. The `yield` gene raises the quality of the products.

## Farm birds

Chickens and ducks share the `farm_bird` template and its behavior. Besides grazing and following the flock a bird:

- **sits in a nest** (`brood`) in the daytime: it walks to the nearest `nest` station and sits there for 40 to 80
  seconds. It gives up after 20 seconds, or when there is no nest, and tries again after 5 minutes. The sitting is only
  the look of brooding; the incubation of eggs comes with breeding.
- **takes a dust bath** (`dust_bath`) on bare ground (`dirt`, `coarse_dirt`, `sand`, `podzol`): grazed grass turns into
  dirt, so a bird bathes where it feeds.
- **roosts** (`roost`) at night when it is tired: it walks to the nearest `coop` station and sleeps there; without one it
  sleeps where it stands.
- **lays an egg** with a flap and a cluck: the `product` event of the egg plays `lay_egg`.

The stations are blocks that you choose in [`stations.blocks`](../configuration/config.md); see [Stations](stations.md).
A species changes the numbers with `behavior.params` (`dust_base`, `brood_base`, `brood_time`, `roost_base`, …) and the
egg with `params` (`egg_item`, `egg_every`).
