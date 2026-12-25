# Changelog

## [Unreleased]

## [0.2.0] - 2026-12-25

- Switch individual mechanics and integrations in [modules/*.yaml](docs/configuration/modules.md).
  Restart for `enabled` changes. Use `/ma reload` to apply settings. Existing `config.yml` values
  seed missing roleplay and integration switches and supply defaults for module settings.
- Disabling genetics pauses reproduction, including incubation. Riding requires simulation and pet
  commands require behavior. Recording injuries preserves passports when taming is disabled.
- Invalid initial content now stops startup before opening a fallback database. Failed reloads
  keep the previous settings. Uncertain saddle releases retain their snapshots and block repeats.
- `/animals store` saves in the background and rechecks access and cargo before issuing a saddle.
  Switching slots during release consumes the correct saddle. An orderly shutdown clears release
  attempts that have not yet started spawning.
  Denied item use no longer releases an animal. Cancelled deaths preserve the animal and its cargo.
- Disabling ownership locks equipment, skin changes and transfers. Castration then requires the
  ownership bypass. Existing fertile eggs remain protected with reproduction off. Disabling feeding
  leaves grass and crops untouched.
- Feeding the last item can tame an animal without opening its card. Favorite foods accept ration
  names. Damage from an owner's projectile now counts toward trust loss.
- Sleeping animals retain elapsed time across unloads. Catch-up respects stage changes, needs,
  pregnancy limits and death. Grazing rechecks the block before consuming it.
- Corrected product cooldowns after reload, cauldron updates, treatment rolls, inherited gene limits,
  panic, movement without a target and behavior history after reload.
- Managers can use a loaded animal's UUID for storage and pet commands. Ownership limits apply
  before imprinting. Disabling roleplay preserves cargo recovery and invalidates obsolete seals.
- Fixed negative block coordinates, namespaced cosmetic fits, and PlaceholderAPI behavior text.

- Mount placeholders ignore unrelated vehicles and support remaining stamina as a whole percentage.

- Animals with animation profiles now play equipment sounds once when entering a state.

- Cosmetics now show and hide sized parts such as `part#saddle/leather@large` correctly.

- Skin checks now include shared models and compare their bones with the applicable breeds and natural variants.

- The cosmetics module releases model trackers when animals unload and avoids redrawing freshly equipped items.

- The optional horse and drake can be ridden after breaking them in with the default starting trust.
  Existing `riding.seats` lists now produce a warning: `seat#` bones set capacity and Paper positions riders.

- Unloading a mount releases its cart. Removing `riding` from a species now ends active rides
  on the next simulation turn after reload.

- Roleplay is now opt-in. Enable `rp-memory`, `rp-interactions` and `rp-documents` and restart to enable
  memory, scars, care gestures, professions, passports, journals and theft checks.
  The starter cat and pigeon do not lose hunger over time.

- Only `cat` (vanilla `CAT` body with custom behavior) and `pigeon` load by default.
  To keep chicken, cow, dog, drake, duck, goat, horse or sheep, copy the matching YAML files from
  `docs/examples/optional/species/` to `plugins/MAnimals/species/` before upgrading. Keep existing
  custom files. All abstract templates, tags and behaviors remain available.

## [0.1.0]

First public release of MAnimals for Paper. Plugin tag: `v0.1.0`. Prerelease example:
`v0.1.0-beta.1`. The separate API 1.0.0 candidate (`api-v1.0.0`) awaits human review.

### Gameplay

- Animals graze, rest, respond to threats and alert their herd. YAML behavior states
  control decisions, sounds, animations and interactions.
- Hunger, thirst, energy and health affect the farm. Set up feeders, drinkers, nests,
  coops and stalls, collect graded products and configure seasonal effects and drops.
- Growth, inherited traits, breeding, illness and treatment give animals a life cycle.
- Tame animals, build trust, assign jobs, manage access and transfer ownership with
  passports. Brands and journals preserve an animal's history. Payment is external.
- Configure skins, equipment, seats and riding controllers, including flight.
  Custom mounts can require additional [models](docs/features/models.md).

### Server administration

- Inspect needs and mood on the animal card. English and Russian translations,
  optional nameplates and placeholders are included.
- Manage namespaced [content packs](docs/configuration/packs.md), validate YAML,
  trace behavior and inspect simulation cost with [commands](docs/administration/commands.md).
- Distance-based simulation and region-aware scheduling limit work per tick.
  [Folia support](docs/development/region-scheduling.md) remains disabled.
- Optional integrations cover custom items, crops, loot, seasons, family access,
  region protection and placeholders.

### Installation and add-ons

Follow the [quick start](README.md#quick-start). When replacing a test build, stop
the server and back up the world, database and plugin folder together before startup.
Restore them together with the previous JAR to roll back. Check model and pack
dependencies with the [manual checklist](docs/release/v0.1.md).

Build add-ons against the matching checkout until `io.github.mrroxandi:manimals-api:1.0.0`
is approved and published. See the [API guide and Truffles example](docs/api/README.md).
