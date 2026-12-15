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
