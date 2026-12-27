# Changelog

## [Unreleased]

## [0.3.0]

### Upgrading from 0.2.0

- Stop the server and back up all worlds, the plugin folder and the database together.
  Saving an existing animal upgrades its data from version 9 to 10 with the `legacy`
  profile. Owners, inventories and variants carry over. The database gains a companion
  collection and optional character IDs. Restore the complete backup to roll back.
- Server files still replace bundled files at the same path. Compare your language,
  profile and behavior files with the new defaults. Run `/ma doctor` and
  `/ma validate --profile companion` to find missing translations and command handlers.
  See the [upgrade guide](docs/administration/upgrade.md).
- BetterModel is optional for vanilla animals. For [custom models](docs/features/models.md),
  set `model_readiness.pack_id` to the UUID sent by your pack provider. Native animals
  keep their vanilla appearance until every connected player confirms the pack.
  Activating a carrier companion requires its owner's confirmation.
- Replace all four [pigeon projects](docs/models/README.md#6-read-the-finished-pigeon-rig)
  together, rebuild the pack and send it with a new UUID. Update any local copies of
  `animations/birds/pigeon.yml` and `behaviors/dove.yml` for the blink and alarm poses.
  The pigeons now have larger eyes, stepped flight feathers and bold wing markings.
  The [Blockbench workshop](docs/models/README.md) starts with six cubes and ends
  with a flock, tagged bones and a [removable brass band](docs/models/brass-band.md).
- `/animals` distinguishes loading, database failure and an empty collection.
  Keep `owner-index-pending/` and `companion-deaths-pending/` writable and private.
  Back them up with the database. Restarting with the same database settings retries
  journaled ownership changes and companion deaths.

### Companions, wildlife and farming

- Open `/animals collection` to adopt a cat, name it or give orders. The menu also
  shows temporary coats granted by an add-on. It supports English and Russian.
  With the GUI off, use `/animals starter`,
  `/animals pets` and `/animals activate <id>`. [Companions](docs/features/companions.md)
  keep their identity when dismissed. The starter profile pauses offline needs and
  allows recovery after a cooldown.
- Assign a [profile](docs/configuration/profiles.md) to give animals of the same
  species different roles. Named profiles control feeding, damage, ownership, commands
  and offline simulation. Removing a profile freezes its animals. With the optional
  [farm example](docs/features/farm.md) installed, use `/ma spawn cow holstein --profile farm`
  to create a dairy cow. Omitting `--profile` keeps the `legacy` default.
- Set up [ambient populations](docs/configuration/populations.md) at named anchors.
  Visitors share area and world limits. Adopting a stray keeps its animal ID and
  frees its population slot. Automatic spawning and native spawn conversion are opt-in.
- Start with small population limits and measure the slowest ticks before increasing
  them. The [workload guide](docs/administration/performance.md) includes a 30-minute
  city test and shows why average tick times can hide large spikes on crowded farms.
- Animals can step around obstacles and birds can take off in a flock and land
  at a safe roost. See the [movement examples](docs/features/behavior.md).
- Use `/animals sethome <id>` and `/animals command <id> home` to send a pet to
  its own safe spot. Configure [care gestures](docs/features/roleplay.md) per
  profile and opt into local recall after a player teleports.
- Bind new companions to an optional character. Existing animals keep their account
  owners. Reissue a lost passport with blank paper to invalidate the old seal.

### Changes to existing behavior

- Pet commands require an awake animal with an owner and a matching behavior.
  `/animals command <id>` lists available orders. Before applying an order, the
  server checks your connection, world, character and permissions again. Orders
  use a separate random stream while awaiting that check, so individual random
  outcomes can change on ticks that process orders.
- Following stops if the owner disconnects, changes worlds or enters a blocked area.
  The [whistle](docs/features/ownership.md) needs a loaded animal in the same world
  and a safe landing beside you. The default range is 128 blocks and a successful
  call starts a 200-tick cooldown.
- One player must complete all the holds when [breaking in an animal](docs/features/taming.md).
  Changing players or feeding the animal interrupts the sequence. Cancelling the last
  hold starts a retry delay. Upgrading discards anonymous progress and keeps trust.
- A confirmed death releases saved cargo once, even when the species is disabled.
  Disabling gameplay modules preserves companion recovery rules. If the species or
  profile is missing at death, the companion stays `PENDING` with its owner and slot
  reserved. Check the logged ID before intervening.
- Dismissal stops if equipment changes during the save. Companion activation and
  wildlife placement recheck the location and applicable viewing rules after
  spawn callbacks. Moving across a visibility boundary updates the model in batches.
- Cancelling a wildlife spawn frees the reserved slot. If a natural conversion
  loses its last observer during placement, an unclaimed animal keeps its
  original body, AI goals and despawn setting.
- Product timers and collection cooldowns survive unloading and companion recovery.
  Cancelled activations no longer deliver overdue products. Needs keep their values;
  a new binding starts with fresh thresholds and no fractional damage carried over.

### Packs and add-ons

- `/ma docs export` lists behavior vocabulary and requirements. Strict packs reject
  reserved behavior words. Existing packs receive warnings.
- Register a module and a behavior state before content compilation from a separate
  Paper add-on. See the [Java and Kotlin example](docs/api/README.md). Restart to
  install or replace modules.
- [Lifecycle callbacks](docs/api/lifecycle.md) distinguish unloading a body,
  retiring temporary wildlife and confirmed death. Use `Pet.submit` to
  [track an order](docs/features/pet-commands.md) and `AnimalPathEvent` to
  observe blocked or deferred routes. Add-ons can veto a recall or read its result.
  If your add-on can stop before MAnimals, write persistent changes as they happen:
  a stopped module cannot receive the final checkpoint.
- Shops can grant a pet with a unique payment key and retry the same grant safely.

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
