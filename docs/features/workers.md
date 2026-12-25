# Professions, pack animals and working dogs

Enable [roleplay](roleplay.md) first. Use `modules/workers.yaml`, `modules/bags.yaml`
and `modules/professions.yaml` to switch these features individually, then restart.

The `rp-interactions` module handles these features. Install the [optional species](../configuration/species.md#optional-species)
used in your scenario (`horse.yml`, `sheep.yml` or `dog.yml`). To [tame](taming.md) one, right-click repeatedly with an empty hand.

## Professions

Give a player `manimals.profession.<id>` to improve the trust earned from matching
[care gestures](roleplay.md). For example, `manimals.profession.trainer` makes a
successful training session worth 1.5 trust instead of 1 with the default settings.
Everyone with management access can still perform the gesture. The highest applicable
multiplier wins. The shared care cooldown still applies.

| ID | Gestures |
|---|---|
| `groom` | Brush, leash |
| `vet` | Treat |
| `breeder` | Pet, carry |
| `smith` | Shoe |
| `saddler` | Harness |
| `butcher` | Carry |
| `leatherworker` | Harness |
| `trainer` | Train |

With roleplay enabled, `manimals.profession.vet` grants the [treatment](health.md) bonus.
Grant `manimals.vet` separately for exact diagnoses. Treatment uses the
medicine's veterinary multiplier, independently of the trust multiplier.

## Bags and caravans

Horses have a nine-slot bag. Add `cosmetic_slots: { bags: {} }` to another species to
give it the same capacity. The animal must be tamed and you need management access.

1. Hold a chest in your main hand and right-click to list the occupied slots privately.
2. Move the chest to hotbar slot 1–9 and select it. Put the cargo in your off hand.
3. Sneak-right-click to swap your off hand with the corresponding bag slot. Use an empty
   off hand to withdraw a stack. The chest stays with you.

The bag belongs to the individual animal. Contents survive unloads, move with the animal
and drop at its location on death. Empty bags before removing the slot from a species.

To lead several pack animals in single file, keep string in your off hand and sneak-right-click
each animal with a lead, starting at the front. Each successful attachment uses one lead.
Keep the whole line within the work radius in the same region while adding animals.
If you already lead two separate pack animals, detach one before extending the line.
Normal lead physics and the care cooldown apply.

## Working dogs

Use `/animals command <animal> follow` to have your dog follow you and gather nearby
animals tagged `#herd` that belong to the same owner. It leaves mounted, leashed and
passenger animals alone. `guard` makes the dog stay and bark when monsters are nearby.
Use `stay` to end either job. Normal [command trust requirements](pet-commands.md) apply.
Dogs work at full simulation detail in their own region, with no offline catch-up.
Use `behavior: { extends: [worker] }` for a custom working dog; `worker` includes `roam` and `pet`.

## Optional `config.yml` settings

```yaml
professions: # trust multipliers, 1–100; 1 disables a bonus
  groom: 1.5
  vet: 1.5
  breeder: 1.5
  smith: 1.5
  saddler: 1.5
  butcher: 1.5
  leatherworker: 1.5
  trainer: 1.5
workers:
  radius: 12         # search radius in blocks for dogs and caravan links, up to 64
  interval_ticks: 40 # dog work interval, at least 1 game tick
  spacing: 4         # herd members within this distance of the dog stay put, 0–64 blocks
  speed: 1.1         # pathfinding speed of gathered animals, 0–4
```
