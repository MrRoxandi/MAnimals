# Breeding and incubation

To allow breeding, add a `reproduction` section to both parent species. Adults of opposite sexes can conceive
when their hunger satisfaction is above `min_hunger`, their cooldowns have ended, they are fertile, and any
configured seasons allow it. The game clock controls pregnancy and cooldowns, and the pedigree stores the birth.

```yaml
reproduction:
  type: live
  min_hunger: 65
  gestation: {duration: 5gd, hunger_mult: 1.25}
  cooldown: {female: 3gd, male: 0}
  pairing_item: "minecraft:carrot_on_a_stick"
  pairing_radius: 6
  castration_item: "minecraft:shears"
  inbreeding_penalty: 1
```

With `manimals.breed`, sneak and right-click with the pairing item to try the closest eligible partner.
The castration item sterilises a non-pregnant animal. These interactions are opt-in, and use the item as a
selector without consuming it. Choose items that are not already used as feed or for collecting products.

Use `hybrids: {donkey: mule}` on either parent species to choose a registered hybrid species, and `sterile: true`
on the hybrid to make it infertile.

## Eggs

```yaml
reproduction:
  type: eggs
  cooldown: 1gd
  clutch: 1
  incubation:
    duration: 3gd
    needs_warmth: true
    cold_limit: 1gd
    warmth: ["minecraft:campfire"]
    egg: "minecraft:egg"
  imprinting: {radius: 4, trust: 80}
taming: [imprinting]
```

Fertile eggs are items with the offspring's genes already inside. Set them down near a brooding animal of the
same species, on an incubator, or on a nest with an adjacent configured heat source. An egg on the ground stops
progressing in the cold and spoils after `cold_limit` continuous cold. While in an inventory or an unloaded chunk,
its simulation is paused. Fertile eggs are not thrown like ordinary Minecraft eggs.

At hatching, the nearest player in the imprinting radius gains the configured trust. The imprint stores an
owner when the offspring species permits `imprinting` in `taming`.

## Addons

`MAnimals.reproduction()` exposes breeding requests, castration and imprinting. `AnimalBreedEvent` is cancellable
for protection integrations. `AnimalBirthEvent.Pre` can replace the inherited genes, traits and personality or
cancel spawning; `AnimalBirthEvent` reports a successful birth.
