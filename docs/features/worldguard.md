# WorldGuard

The bridge is added when WorldGuard is installed and `modules/bridge-worldguard.yaml` is enabled. Without
WorldGuard every place allows everything, no flag exists, and `region()` and `region_flag()` are off (a rule that uses
them is switched off with `MA-CFG-030`).

## Flags

All flags except `manimals-theft` are `allow` by default. Theft requires an explicit allowance.

| Flag | What it guards |
| --- | --- |
| `manimals-ride` | mounting an animal and staying on it; a rider is thrown off when the region closes |
| `manimals-fly` | rides of species with `worldguard.require_flag: manimals-fly` |
| `manimals-breed` | breeding at the place of the dam |
| `manimals-wild-spawn` | natural spawn of the animals of a species |
| `manimals-damage` | damage that players (and their arrows) deal to animals |
| `manimals-theft` | [leading away another player's animal](roleplay.md#passports-and-brands) without a passport |
| `manimals-pet-enter` | targeting the owner at their location and recalling to the caller's area |
| `manimals-recall` | [manual recall](ownership.md#manual-recall) at the animal, caller and landing |

## Species

```yaml
worldguard:
  dismount_on_damage: true   # the rider falls off when the animal is hurt
  require_flag: manimals-fly # one more flag that must allow riding
```

## Conditions

```yaml
- when: region(spawn) -> calm
- when: !region_flag(ride) -> restless   # also region_flag(manimals-ride)
```

## API

`MAnimals.protection()` gives the `ProtectionProvider` (null without the bridge: allow everything). A bridge of another
protection plugin registers its own in `Registries.protectionProviders` in `onLoad`.
