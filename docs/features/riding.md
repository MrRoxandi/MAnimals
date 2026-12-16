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

Seats are the `seat#<name>` bones of the model; the first rider steers, a model without seat bones has one seat.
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
lead. Which one moves an animal is chosen every second by the first that names one:

1. a handler of `ControllerResolveEvent` that sets `controller`;
2. the animal itself: a worn cosmetic that enables `controller:<id>`;
3. the situation (`ground`, `water`, `harness`) in `riding.controllers`;
4. the species default, `riding.controllers.default`;
5. the controller named like the situation, else `ground`.

An addon adds a controller with `Riding.register(id, controller)` and changes one with `Riding.decorate(id, priority)
{ inner -> ... }`; a decorator runs from the lowest priority to the highest, so the greater has the last word (a floor
of ice that lowers the brake, for example). An id nobody registered runs as `ground`.

Not done yet: the breed step of the chain (breeds have no riding section), flying and swimming controllers, the load
from the weight of a cargo.
