# Riding

Right-click an animal with an empty hand (not sneaking) to sit on it. You may sit when you have the `ride` right on it
(the owner always has it), its trust is at least `riding.min_trust` (default 50), everything in `riding.requires` is
worn (usually the `saddle` cosmetic), it is grown up (or its stage says `rideable: true`) and a seat is free. A refusal
is told in chat (`riding.<reason>` in `lang/`).

```yaml
riding:
  controllers: { ground: ground }
  input: { gallop: SPRINT, jump: JUMP, ability_1: SWAP_HANDS }
  gaits: { walk: 0.4, trot: 0.7, gallop: 1.0 }   # shares of the gene `speed` (blocks per tick)
  requires: saddle                  # an id or a list of cosmetic ids
  min_trust: 50
```

Each `seat#<name>` bone adds one place. A model without seat bones has one place. The first rider steers.
Paper positions passengers on the body. Moving or reordering bones does not position riders, and
`riding.seats` is ignored with a warning.

The optional horse and drake use `breaking` and `min_trust: 10`, matching the default starting trust.
Right-click an adult repeatedly with an empty hand until it bonds with you, then click again to ride.
If you change `taming.trust.start`, adjust the examples' threshold or provide a way to earn more trust.

W/S/A/D and Space come from the client input: forward is a trot, forward with the sprint key is a gallop, backwards
or sideways alone is a walk, A/D turn. A gallop spends stamina (the gene `stamina`, 100 by default); at zero the animal
walks until it has recovered 30%. The `recovery` gene controls recovery per tick. Standing doubles recovery;
feeding adds one second of rest. Getting off and back on a loaded mount preserves stamina and cooldown.
Space jumps by the gene `jump`. Models can supply `ride_idle`, `ride_walk`, `ride_trot` and `ride_gallop`;
missing clips fall back to `idle`, `walk`, `walk` and `run` respectively.

The behavior gets the events `mount` and `dismount` (the built-in `mount` template, which `ungulate` extends, moves
`activity` to `ridden`). `throw_rider{chance=50%}` throws the riders off. API: `MAnimals.riding()` gives `Riding`;
the events are `AnimalMountEvent` (cancellable), `AnimalDismountEvent` and `AnimalInputEvent`.

The built-in template rolls once when a ridden animal panics. The `manimals-ride` region flag applies both on
mounting and during the ride.

## Controls and active traits

Use `SPRINT`, `JUMP`, `SNEAK`, `FORWARD`, `BACKWARD`, `LEFT` or `RIGHT` for `gallop` and `jump`.
Addons can override them per player with `Riding.layout(player, gallop, jump)`; pass `null` to restore a
species binding. These are client actions, so the player's own Minecraft key bindings still apply.

```yaml
traits:
  dash: { chance: 5%, active: true, cost: 30, cooldown: 20s }
```

Swap hands (F by default) selects the first active trait the mount inherited. The driver spends stamina
and sends `ability{trait=dash}` to the behavior, where you define the effect. During cooldown or without
enough stamina the key is reserved but nothing is spent. Without an active trait, hand swapping works normally.

## Controllers

A controller turns the input of the rider into the next speed and heading of the mount. The ground one is the default;
`harness` (a cart: the load of `Riding.setLoad` against the gene `draft` slows the start, curves are wide) is used
while a cosmetic that `enables: [harness]` is worn, and `leash` walks a leashed animal after the player who holds the
lead. The first matching rule wins. The choice updates every second and when the situation changes:

1. a handler of `ControllerResolveEvent` that sets `controller`;
2. a worn cosmetic that enables `controller:<id>`, then the first inherited trait with `controller` in file order;
3. the situation (`ground`, `air`, `water`, `harness`, `leash`) in `riding.controllers`;
4. `controller` in the breed, for example `breeds: { shire: { controller: heavy } }`;
5. the species default, `riding.controllers.default`;
6. `leash` or `harness` when applicable, otherwise the movement class (falling back to `ground`).

An addon adds a controller with `Riding.register(id, controller)` and changes one with `Riding.decorate(id, priority)
{ inner -> ... }`; a decorator runs from the lowest priority to the highest, so the greater has the last word (a floor
of ice that lowers the brake, for example). An id nobody registered runs as `ground`.

## Flight and swimming

Install the [optional `drake.yml`](../configuration/species.md#optional-species), which extends `flyer`.
Supply your own `drake_baby` and `drake` models for the hatchling
and later stages. Only the adult can be ridden. `/ma spawn drake` gives you an adult to tame.
For imprinting, first configure [egg reproduction](reproduction.md). To configure another species:

```yaml
extends: [flyer]
body: { type: carrier, hitbox: { width: 3.0, height: 2.5 } }
riding:
  controllers: { ground: ground, air: flying, water: swimming }
  flight: { max_height: 220, stamina_drain: 2/s, glide: true, dive: true }
```

Press jump or reach full gallop to take off. Move forward and look up to climb or down to dive.
Release forward to glide with momentum, or use `air: hover` to hold altitude instead. `max_height`
is an absolute Y coordinate. Exhaustion forces a descent. The `manimals-fly` flag also applies
at the next position, so a mount cannot fly into a denied region.

Use `extends: [swimmer]` for aquatic species. Jump rises; moving forward follows the rider's pitch.
For unmounted carriers, an addon can replace path selection with `MAnimals.navigator(navigator)`.
Choose a neighboring cell using the supplied clearance check, or return `null` to stop.
Use the check only during `next` on the calling thread. Ground steps change one horizontal
coordinate by one block and can change height by at most one block. Swimmers and fliers
move one cell along one axis. The plugin checks the [route](behavior.md#carrier-bodies)
again before moving.
Calling `MAnimals.navigator(null)` restores the built-in search.

## Trailers

On the mount's thread an addon can call `riding.hitch(animal, cart, 2.0)` with a chest minecart within six
blocks and a cosmetic enabling `harness`. Check the return value: a cart can only belong to one mount.
In this example a full stack weighs 2 and half a stack weighs 1, in addition to `setLoad`. A higher `draft`
gene reduces the slowdown. The cart follows the ridden mount with two blocks of slack.

Call `riding.hitch(animal, null, 0.0)` to detach. Links are temporary and break when the mount unloads,
the cart goes out of range or the two are in different regions during a ride. The cargo stays in the cart.
