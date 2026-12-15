# Riding

Right-click an animal with an empty hand (not sneaking) to sit on it. You may sit when you have the `ride` right on it
(the owner always has it), its trust is at least `riding.min_trust` (default 50), everything in `riding.requires` is
worn (usually the `saddle` cosmetic), it is grown up (or its stage says `rideable: true`) and a seat is free. A refusal
is told in chat (`riding.<reason>` in `lang/`).

```yaml
riding:
  controllers: { ground: ground }   # read; only the ground controller exists so far
  input: { gallop: SPRINT }         # read, not used yet
  gaits: { walk: 0.4, trot: 0.7, gallop: 1.0 }   # shares of the gene `speed` (blocks per tick)
  requires: saddle                  # an id or a list of cosmetic ids
  min_trust: 50
```

Seats are the `seat#<name>` bones of the model; the first rider steers, a model without seat bones has one seat.
W/S/A/D and Space come from the client input: forward is a trot, forward with the sprint key is a gallop, backwards
or sideways alone is a walk, A/D turn. A gallop spends stamina (the gene `stamina`, 100 by default); at zero the animal
only trots until it has recovered 30%, and rests faster when it stands. Space jumps by the gene `jump`.

The behavior gets the events `mount` and `dismount` (the built-in `mount` template, which `ungulate` extends, moves
`activity` to `ridden`). `throw_rider{chance=50%}` throws the riders off. API: `MAnimals.riding()` gives `Riding`;
the events are `AnimalMountEvent` (cancellable), `AnimalDismountEvent` and `AnimalInputEvent`.

Not done yet: the other controllers (flight, swimming), the F key traits, the player's own key layout, `PoseDriver`,
the region flag, stamina from food and a stamina bar.

## Controllers

A controller turns the input of the rider into the next speed and heading of the mount. The ground one is the default;
`harness` (a cart: the load of `Riding.setLoad` against the gene `draft` slows the start, curves are wide) is used
while a cosmetic that `enables: [harness]` is worn, and `leash` walks a leashed animal after the player who holds the
lead. Which one moves an animal is chosen every second by the first that names one (R-RIDE-02):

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
