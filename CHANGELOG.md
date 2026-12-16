# Changelog

All notable changes to MAnimals are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[semantic versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.5.0] - 2026-12-17

Back up the world, plugin folder and database together before upgrading. Rebuild add-ons
against the [API candidate](docs/api/README.md). See the [manual checklist](docs/release/v0.5.md)
for required models, pack dependencies and checks before deployment.

### Added
- Add-on API guide, a tested Truffles module example and a required JVM ABI comparison in CI.
- Region-aware scheduling for animal turns, block work and display updates, plus
  [1,000-animal load and decision benchmarks](docs/development/region-scheduling.md).
  The regionized path recovers preloaded animals and eggs, schedules animation per body,
  limits searches to owned regions and checks ownership before final saves.
  Folia remains disabled pending integration and live-server verification.
- [Content packs](docs/configuration/packs.md) from folders or ZIPs, with dependencies, namespaced
  content, priority patches, create-only model and item imports, and `/ma pack` management.
- Animal passports, owner brands and a portable life journal. Presenting the original passport
  transfers ownership; the opt-in `manimals-theft` flag allows leading an animal without taking title.
- Natural, gene-filtered colour variants under species and breeds, breed-specific cosmetic skins,
  and animation profiles with transitions, bone layers and timed behavior events. Includes a
  pigeon with two breeds and four [example models](docs/models/).
- [Content authoring commands](docs/administration/commands.md#authoring-content) for JSON Schema and DSL
  exports, template-based species creation, language extraction and read-only previews. Optional `dev-mode`
  reloads stable YAML edits. Successful loads now migrate server files with comments and dated backups.
- Animals remember individual players, share a cooldown across care gestures and can keep
  visible scars. Added localized nearby emotes, hit zones and the `AnimalMemory` module API.
- Herd leaders, shared danger alerts and defense, plus a `predator` template that hunts listed prey.
- [Profession permissions and configurable care bonuses](docs/features/workers.md), persistent
  horse bags, single-file caravans and working dogs that gather livestock or bark at monsters.
  Horses, sheep and dogs can be tamed with repeated empty-hand clicks.
- Flight, hovering and swimming controllers, the `flyer` and `swimmer` templates and a rideable adult
  drake. Unmounted carriers can route around obstacles using a replaceable navigator.

### Fixed
- PostgreSQL can create and upgrade item storage. Interrupted MariaDB position upgrades resume on startup.
- Storage flushes recent changes and keeps a pending snapshot until the released animal is bound.
  Retry the same item after an interruption. Back up the database before upgrading.
- Pet commands, whistles and presence notifications use animal IDs. Death frees ownership slots.
  Position updates no longer wait for a database read or reset the ownership date.
- Empty-hand interactions reach riding and breaking. Breeding, castration and player damage respect access rights.
- Simulation time follows the game clock. Periodic saves share the tick budget, and sleeping animals stop navigating.
- Behavior decisions use server-thread placeholder values, recover from provider errors and discard stale results.
- Drinking the last water level empties the cauldron. Reload rejects a non-map settings file.

## [0.4.0] - 2026-12-16

This release includes the growth and genetics work since 0.2.0. Back up the world and database together
before the first start. Recompile addons against 0.4.0, especially implementations of riding and model services.

### Added

- MarriageMaster spouses can feed, milk and ride the owner's animals. Set `bridges.marriagemaster` to
  `false` before startup to disable family access.
- Traits and breeds can select movement controllers. Addons can couple a chest minecart to a harness;
  the weight of its contents affects acceleration and speed. Leashes now use the controller selection event.
- Configure mounted controls and active traits. Mounts now lean in turns, use riding animations, slow to
  a walk when exhausted, recover from food and can throw riders in a panic.
- Change skins in the animal card, use baked texture sets and breed defaults, and restrict skin changes
  to owners. Granting a skin now preserves earlier grants across species. `/ma validate` checks skin bones.
- Equip and remove cosmetics from the animal card, keep item metadata, configure armor, movement animations
  and sounds, and adjust attachments with `/ma cosmetic tune`. `/ma validate` lists species and item matches.
- BetterModel now resolves nested model IDs such as `cosmetics/bow` by file name for animal models,
  attachments, bones and animations.

- Species can define lifespan and a death window, diseases and contagion, and treatments with a veterinary
  bonus. The life journal records illnesses, cures and cause of death; veterinarians can see diagnoses in the
  animal card. A `sick` behavior template is available for disease animations.

- Cosmetics: `cosmetics/*.yml`, `/animals equip` and `unequip`, renders `part`, `attach` and `composite` with size
  variants, the lookup skin > species > template > default, the reasons to refuse an item, hides and enables. API:
  `Cosmetics`, `Cosmetic`, `CosmeticRender`, `CompiledSpecies.templates`, `AnimalControl.tracker` and `modelOf`.
- Skins: `skins:` of a species (a look per stage, own renders of cosmetics, rare skins by chance or gene), skins owned by
  a player or an animal, `/animals skin`, `MA-COS-020` when a skin lacks tag bones. API: `Skins`, `SkinProvider`,
  `CompiledSkin`, `CompiledSpecies.skins`, `Animal.skin`, `AnimalControl.setSkin`, `MAnimals.skins()`.
- Riding: `riding:` of a species, sitting on an animal by trust, right and saddle, ground steering with gaits, jumps and
  stamina, seats from `seat#` bones, the `mount` behavior template and `throw_rider`. API: `Riding`, `RidingSpec`,
  `RideInput`, `RideReasons`, `AnimalMountEvent`, `AnimalDismountEvent`, `AnimalInputEvent`, `CompiledSpecies.riding`,
  `MAnimals.riding()`.
- Controllers: movement selection, `ControllerResolveEvent`, the `harness` and `leash` controllers, `Riding.register`,
  `decorate`, `controllerOf` and `setLoad`, `MovementController`, `RideState` and `RideContext`.
- WorldGuard bridge: the region flags `manimals-ride`, `manimals-fly`, `manimals-breed`, `manimals-wild-spawn` and
  `manimals-damage`, the conditions `region(name)` and `region_flag(name)`, riders thrown off when a region closes
  (`worldguard.dismount_on_damage` also on damage). API: `ProtectionProvider`, `ProtectionFlags`,
  `Registries.protectionProviders`, `MAnimals.protection()`, `RideReasons.REGION`, `RidingSpec.requireFlag`.
- Pet commands: `/animals command` (follow, stay, sit, home, guard) by trust, `owner_join` and `owner_leave` events, the
  behavior template `pet`; behaviors read `trust`, `owner_online`, `owner_near` and `@owner`. API: `Pet`, `PetCommands`.
- Storage: `/animals store` keeps an animal in an item that lets it out once (table `stored_animals`, migration V3).
  API: `Storage`, `StoredAnimals`, `StoredAnimal`.
- Ownership: access rights per player, limits per player (`manimals.limit.<n>`) and per chunk, releasing, the owners
  index with last positions, `/animals` (list, name, access, release, whistle). API: `Ownership`, `OwnerIndex`,
  `AccessGroupProvider`. The database gets migration V2 for the index columns.
- Taming and trust: feeding, breaking in, imprinting, capture and purchase methods, a trust scale that grows with care
  and falls with hunger, blows and long absence, and running away. API: `Taming`, `AnimalTameEvent`,
  `AnimalBondChangeEvent`, `CompiledSpecies.taming`.
- The animal card has genes and traits, a three-generation pedigree, and a life journal. A spyglass or
  `manimals.card.breeder` reveals exact genes. With `card.gui: false` and `card.chat: true`, the card is shown in chat.
- Added breeding, pregnancy, fertile eggs, incubation, imprinting and configured hybrids. Breed and birth events
  let addons deny pairing or customise inherited genes; births populate the pedigree and journal.
- SQLite (default), MariaDB, or PostgreSQL stores the pedigree and life journal. Choose the backend with `db.type` in `config.yml`.
  Schema migrations run on enable, every write goes through one queued database thread and finishes on disable; the
  tables include `pedigree`, `owners_index`, `stored_animals` and `life_journal`.
- API: `Pedigree` and `MAnimals.pedigree()` store the parents of a newborn, keep the life journal of an animal and
  compute Wright's coefficient of inbreeding over a number of generations.

### Changed

- The animal card uses the bundled DevNatan Inventory Framework. Edit layouts and actions in `menus/` and
  localized MiniMessage text in `lang/`. zMenu is no longer required.
- Configuration, expressions and action strings now use Quill `0.4.0` from JitPack: the YAML loader, node
  types, diagnostics, value types, templates, merging, pack patches, schemas and expression compiler are the library's,
  and the local copies were removed. Generic problems are reported with `QL-…` codes; the game keeps its `MA-…` codes.
- Durations keep the full `Long` tick range (`gd` is registered as a game unit); the game density, provided ids and
  formulas are registered as Quill value types.
- Action lines are lexed by `quill-actions` (`ActionLine`/`ActionArgument`); behavior states, regions, transitions and
  their runtime remain the game's own.
- Species and template files use quoted tags such as `diet: ['#grain', '#seeds']` or `tags: ['#predator']`.
  Unversioned and version 1 files accept bare tags on load without rewriting the files. Products and drops that name an item of a
  plugin that is not installed are skipped with a warning, so the rest of the species still loads.
- `/ma` is registered as typed Cloud routes: the subcommands, `debug lod|tag`, `behavior graph|trace|set|emit` and the
  numeric `time` multiplier are parsed by Cloud; only free-form gene and event tails stay greedy.
- Background decisions run through MCCoroutine. The scheduler discards pending results when shutdown starts.

### Fixed

- The built-in breeds of cow, goat, sheep, chicken and duck move the `yield` gene of a spawned animal again: the gene
  sets `sd: 0.1`, without which the mean of a breed was ignored.
- Behavior words such as `season_change` and crop actions now detect installed plugins.

### Growth and genetics

- Genetics and traits: the `genetics` module rolls the genes, traits and character of a newborn from its two parents
  — a numeric gene is the mean of the parents plus a `mutation` inside the bounds of the species, an allele gene takes
  one allele from each parent and shows the one first in its `dominance` order, a trait falls with its `chance` and
  is `traits.inherit_mult` times as likely when a parent has it (never above `traits.max_chance`), and each character
  axis mixes the mean of the parents with a wild roll by `personality.inheritance`. A wild animal rolls a numeric gene evenly, or as
  `normal(mean, sd)` around the mean of its breed when the gene sets `sd`. The `size` gene scales the model
  by 0.85 to 1.15 times on top of the scale of its stage, and `/ma inspect` shows the genes, alleles and traits. See
  `docs/features/genetics.md`.
- API: `Gene` and `Offspring` values, the `Genetics` service with `MAnimals.genetics()`, `Registries.genetics`,
  `Animal.breed`/`genes`/`personality`/`traits`, `GeneSpec.Range.sd`, `TraitSpec` and `CompiledSpecies.traits`. An
  animal keeps its traits in the data of the entity.
- The warning `MA-CFG-023` when a breed sets the `mean` of a gene that has no `sd`, so the mean would not move
  anything.
- The condition `trait('fast')` of a behavior is 1 when the animal has the trait and 0 otherwise.
- Stages and growth: an animal lives through the `model.stages` of its species, in the order of the file, for the
  `duration` of each stage, and moves on as game time passes. Its model grows smoothly from the `scale` of a stage to
  the scale of the next one, a delicacy makes a young animal grow faster (`growth.feed_bonus`, at most
  `growth.max_bonus_per_day` a day), `rideable` says which stages may carry a rider, and an `old` animal gives its
  timed products by `aging.productivity`. An animal that changes a stage gets the `stage_change` event, and
  `/ma inspect` shows the stage. See `docs/configuration/species.md`.
- Behavior templates of a stage: `stages.<stage>.behavior.add_templates` compiles a behavior of its own for a stage of
  a species, with those templates after the `extends` of the species.
- The look of a breed: a breed file overrides `model.stages.<stage>` (`model`, `item`, `scale`) and
  `model.animations`/`fallback` on top of its species, so one breed can be drawn with its own model. A breed has no
  cosmetic slots.
- API: `StageSpec.behaviorTemplates`, `StageAppearance`, `CompiledBreed.stages`/`animations`/`animationFallback`,
  `GrowthSpec`, `AgingSpec`, `CompiledSpecies.growth`/`aging`, `Animal.stage` and `ModelBackend.setScale`. An animal
  keeps its stage in the data of the entity.

### Integrations

- RealisticSeasons bridge: the `season` and `temperature` conditions, the `season_change` event and the `seasons:`
  multipliers of a need come from the season of the world. Without the plugin the words are off and `seasons:` is
  ignored with the warning `MA-CFG-031`; the species still loads. See `docs/features/seasons.md`.
- CustomCrops bridge: the targeter `@crop{r, ripe}` and the mechanics `eat_crop`, `fertilize` and `till` reach the
  plantings of CustomCrops — an animal eats a ripe planting, feeds it its manure and tills the ground for it. The
  bridge is its own Gradle module, is loaded only when CustomCrops is installed (`bridges.customcrops: false` turns it
  off) and its API never reaches the jar. Crops stay food through the item tags without it. See
  `docs/features/crops.md`.
- The API of a module can register a crop provider (`CropProvider` in `Registries.cropProviders`), and the crop words
  are off with `MA-CFG-030` when CustomCrops is not installed.

## [0.2.0] - 2026-12-10

### Added

- Farm content: species `sheep`, `goat` and `duck` next to `chicken` and `cow`, each with its products (eggs into a
  nest, milk with a bucket, wool with shears) and breeds that move the `yield` gene. Farm birds sit in a nest, take a
  dust bath on bare ground and roost in a coop at night. The `product` event of a behavior is now a known word. See
  `docs/features/farm.md`.
- Products: the `products:` section of a species (`item`, `amount`, `every`, `tool`, `cooldown`, `station`,
  `consume_tool`). A timer product lands at its station or at the animal, an action product (a bucket or shears on a
  right click) goes to the player; the item carries the quality, species and farm. The quality, 1…5, comes from the
  satisfaction, the comfort and the `yield` gene. See `docs/features/products.md`.

- Needs: `hunger`, `thirst`, `energy`, `social` and `comfort` from the `needs` section of a species, with `need(x)`,
  the `need` mechanic, the `need_low`/`need_critical` events, weight and the `starvation`/`dehydration` damage, and
  the `light`/`medium`/`hardcore` realism presets. Built-in modules now load through the public API. See
  `docs/configuration/needs.md`.
- Item providers and tags: `tags/items.yml`, `tags/diet.yml` and `tags/entities.yml` are expanded once at load
  through every installed item provider, with nested tags, rations, and a report of an unknown item, an unknown tag
  or a plugin that is not installed. `holding(item|#tag)` is a new condition of a behavior.
- CraftEngine bridge: items and blocks of `craftengine:<id>` in tags and conditions, switched by
  `bridges.craftengine`. A bridge is now its own Gradle module, and `manimals-bridge-template` is the skeleton of one.
- Nightly smoke workflow: a scheduled build with the tests and the validation of the built-in content.
- Localization and placeholders: the text of `/ma` and of the `message`, `actionbar` and `emote` mechanics comes from
  `lang/<locale>.yml` (MiniMessage, the language of the client, English as the fallback), the bridges of
  PlaceholderAPI (`%manimals_*%`) and MiniPlaceholders (`<manimals_*>`) show the same values, and `papi('%…%')` reads
  a placeholder in a condition. See `docs/configuration/localization.md`.
- Feeding: a species writes `diet` and `favorite` on its `hunger` need; food is fed from a hand (the `fed` event),
  eaten from the ground with the `eat` goal and mechanic, and grazed as grass that turns into dirt. The quality of a
  food scales its hunger and weight, and the favourite food raises `excitement`. See `docs/features/feeding.md`.
- Stations: a block of `stations.blocks` becomes a typed station (feeder, drinker, nest, incubator, stall, coop,
  hive), a per-chunk index finds the nearest one without scanning blocks, and an animal uses it with the
  `use_station` goal and the `@station` targeter. A feeder loses one item, a water cauldron one level, and a stall
  collects dirt that a shovel cleans; `thirst` is back in the built-in templates and the built-in animals drink from a
  water cauldron. See `docs/features/stations.md`.
- Death and drops: every death records its reason (`starvation`, `dehydration`, `disease:<id>`, `old_age`, `predator`,
  `player`, `environment`, `other`) and is published as `AnimalDeathEvent`; a species describes its own loot with
  `drops:` and may name a RoseLoot table with `death_loot:`, through the new `manimals-bridge-roseloot`. See
  `docs/features/death.md`.
- Animal card and nameplate: Shift+right-click with an empty hand opens a zMenu card built from the `guiTabs` of the
  modules, with a state tab of the needs, the weight, the health and the mood of an animal and a permission per tab;
  a sneaking player nearby sees a nameplate with the name, the mood and the hunger. `card.gui`, `card.tags` and
  `card.tag_radius` of `config.yml` turn them off. See `docs/features/card.md`.

### Fixed

- A state that is entered again (`on: goal_done -> patrol`) starts its `goal` again; before, the finished goal was kept and the animal stood still.
- The search for a block (`graze`, `@block`) skips chunks that are not loaded instead of loading them on the tick.
- `%manimals_mount_mood%` and `%manimals_mount_speed%` answer only on the main thread, so a scoreboard plugin cannot bind an animal from another thread.
- A catch-up after a long unload gives at most eight products of one kind at once, and the dirt of a stall is added once a minute of game time.
- The server tick starts after the content is loaded.

### Changed

- API: `AnimalModule.onForget(animal)` tells a module that an animal died, so it drops what it keeps for it.
- API: `AnimalModule.onTick`/`onCatchUp` are replaced by `onSimulate(SimulationTurn)`; `MAnimals.control()` gives a
  module the needs, the weight, a behavior event and damage of an animal. `Registries` has `needs`, `personalityAxes`
  and `emotions`, and `CompiledSpecies` has `needs`.
- API: `BehaviorRuntime.goto(region, state)` moves a region as the `goto` mechanic does, which the emotions use for
  the `mood` region.
- An animal at full detail looks at its `when` conditions once in five game ticks; its events, guards and timers are
  still taken every tick, so a hit is never delayed.

## [0.1.0] - 2026-12-09

### Added

- Project skeleton: Gradle modules, CI and release workflows.
- All base modules, shared build conventions, ktlint, detekt and Kover.
- The plugin loads the Kotlin standard library through Paper and logs its version on enable.
- Config engine: templates (`extends`, `abstract`), parameters (`${name}`), merge operators (`key+`, `key-`,
  `key!`, `~`, `"*1.5"`), realism preset multipliers and content pack patches. The plugin does not load configs yet.
  A parameter that only a child declares and nothing uses is reported as a likely typo. Packs can patch files of
  other packs and built-in files, never the files of the server owner.
- Example template `ungulate`, so the example horse can be built.
- Config validation: unknown keys are reported with the likely spelling, wrong values and missing keys are
  errors, and rules that need an absent plugin are switched off with a warning. Sorted reports for the console
  and the chat, and JSON Schema generation for editors.
- Expressions for conditions and formulas: the short syntax (`mood=panic`, `x in 0.2..0.5`, `#predator`, `30s`),
  unknown names and wrong types reported at load with the likely spelling, and a sandbox that lets a config or a
  content pack reach only the registered words. The plugin does not load configs yet.
- Behavior DSL compiler: behavior templates (`extends`, `params`, `override`, `add`, `remove`, `add_templates`), the
  one-line transition and action forms, checks for targets, unknown words, animations, unreachable and dead-end states,
  instant cycles and abstract states not marked `abstract: false`, the `emotions`/`idle_variants` sugar, and Mermaid and DOT graph export.
  The plugin does not load behavior yet.
- Behavior runtime: one parallel region per `mood`/`activity`/`posture` and of addons with exactly one active leaf,
  event, condition, time and `done` transitions, `min_time`/`max_time`/`cooldown`, `history`, utility `choose`,
  signals between regions and animals, variables with decay and ttl, a guard against instant loops, and a snapshot
  that survives a restart or `/ma reload`. Actions leave the engine as intents for the server to apply. The plugin
  does not load behavior yet.
- The first public API for addons: namespaced ids, typed registries with overrides, priorities, decorators and a freeze
  after `onLoad`, the module lifecycle (`onLoad`, `onEnable`, `onReload`, `onDisable`, `onTick`, `onCatchUp`), base
  events, services and provider interfaces. The core builds the plugin around it: module order by `requires` and
  `replaces`, an atomic content snapshot that keeps the old one on a failed load, `/ma reload` and `/ma validate` that
  report every diagnostic, wall-clock and server-tick clocks, and a scheduler abstraction.
- The content loader reads `species/`, `templates/`, `behaviors/` and `cosmetics/`, takes constants from `config.yml`,
  merges templates with the existing config engine, validates against the registered schemas, and writes warnings and
  errors to the server log. The plugin still starts without any content.
- Curves for expressions: `curves.yml` names lists of `[x, y]` points, and `curve(name, x)` reads them with linear
  interpolation. Broken curves and unknown curve names are errors with their file position. The plugin does not
  compile expressions of content yet.
- Species and breeds: `species/` and `breeds/<species>/` are compiled and checked (body, movement, stages,
  animations, tags, genes, cosmetic slots); see `docs/configuration/species.md`. Keys of species files are now
  validated, and an unknown body, a broken gene or a species without a body is an error.
- Animals: the API can read species, spawn an animal with random genes inside the species bounds, and read an animal
  back from its entity. The data is saved on the entity under `manimals:individual` with a format version. Animals of
  a removed species are frozen with their data kept. There is no spawn command yet.
- Game time now advances with the server ticks and is kept across restarts in `data/game-time`.
- API changes: `Registries` has typed properties (`moduleData`) instead of `registry(kind)` and `RegistryKinds`;
  `Animals`, `Species` and `Spawner` have methods; new `CompiledSpecies` types and `ModuleDataCodec`.
- Bodies: animals are taken up when their chunk loads and saved when it unloads, when the server stops and every
  `storage.flush` of `config.yml` (default 30s). The body loses the vanilla goals that wander, panic, breed or look for
  and follow food; `body.remove_goals` of a species replaces the list. See `docs/configuration/species.md`.
- Carrier bodies can be spawned: an invisible, silent pig without AI, scaled to fit into the hitbox.
- A gene added to a species is rolled for the existing animals from their own seed.
- The body of an animal no longer transforms into another mob.
- Individual data format 2 keeps the time an animal has spent loaded; format 1 is migrated when read.
- Models: animals wear the BetterModel model of their species (the `adult` stage), `part#` bones start hidden, and a
  missing model leaves the vanilla look with a warning. See `docs/features/models.md`.
- Animations: the model plays `idle`, `walk`, `run`, `swim`, `fly` or `fly_idle` after the movement of the body, with
  idle variants, fallbacks and the `model.animations` names of the species; the `animation` section of `config.yml`
  sets the speeds, the pause between variants and `anim_timeout`.
- Behavior runtime: a transition waits for the `exit_anim` of the state it leaves, at most `anim_timeout`, and
  `idle_variants` no longer replace the loop animation of a state.
- Behaviors run on the animals: goals, mechanics, targeters, events and conditions, the flows `sequence`, `random`,
  `chance`, `repeat` and `if`, and the `behavior` section of `config.yml`. See `docs/features/behavior.md`.
- `behavior` settings for the default radii of `wander` and `flee`, the distance of `follow`, the power of `jump` and
  `leap` and the speed of carriers. Words that do nothing yet are named in a warning, and `goto`, `cooldown` and `var`
  with a targeter other than `@self` are errors.
- Individual data format 3 keeps the behavior of an animal; older data is migrated when read.
- API: `Registries.behaviorStates` for states written in code (`BehaviorStateType`).
- Character: every animal rolls the five axes `bravery`, `aggression`, `sociability`, `curiosity` and `docility`
  around the `personality` means of its species, using `personality.spread` of `config.yml`. A character saved once
  stays; older animals get one on their next load from their own seed. The axes are conditions of a behavior.
- Emotions: an emotion has a strength from 0 to 1 and fades with the half-life of `emotions.<name>.half_life` of
  `config.yml` (30 seconds by default, one game day for `longing`). The `emotion` mechanic raises it, `emotion(name)`
  reads it, the strongest emotion above `emotions.threshold` moves the `mood` region to the state of its name, and
  fear above `emotions.panic.threshold` turns into `panic` for an animal with `bravery` below
  `emotions.panic.bravery_max`. See `docs/features/behavior.md`.
- Individual data format 4 keeps the character and the emotions of an animal; older data is migrated when read.
- Commands: `/ma` is registered on Cloud through a Paper bootstrap and no longer on `BasicCommand`. It has
  `reload`, `validate [species]`, `spawn <species> [breed] [gene=value…] [--at world,x,y,z]`,
  `inspect [entity] [--source path]`, `debug lod|tag`, `behavior graph|trace|set|emit` and `time [multiplier]`,
  each behind `manimals.admin` or `manimals.admin.<command>`. See `docs/administration/commands.md`.
- The debug tag draws the active regions, emotions and the last `choose` scores above an animal.
- `/ma time` changes only the game clock of the animals; `0` stops it and `2` runs it twice as fast.
- Levels of detail: an animal near a player runs at full detail, one further away runs simplified, and one with no
  player within 96 blocks sleeps (no decisions, needs once a minute). A tick budget (`simulation.budget`) serves
  the animals round-robin and no animal waits more than `max_skip` ticks. `/ma debug lod` shows the levels.
- A load of an animal catches up on the game time it was not loaded, at most `simulation.catchup.max` (3 game days).
- Built-in content ships in the jar: the templates `farm_bird` and `ungulate`, the behaviors `base/animal`, `herd`,
  `prey` and `grazer`, and the species `chicken`, `cow` and `horse`. Files of the server replace them one by one.
  Without their models the species look vanilla, with a warning in the log.
- `behavior.vanilla_tags` of `config.yml`: wolves and foxes are `predator`, so `@nearest{tag=predator}` finds them.

### Changed

- `body.type` accepts only mobs or `carrier`; other living entities such as `ARMOR_STAND` are now an error.
- API: `CompiledSpecies` has `removedGoals`.
- API: `ModelBackend` has `removeTracker(entity)`, and `boneWorldTransform` returns null for a missing bone.
- API: `ModelBackend.listAnimations` returns the animation names with their length in ticks (a map, was a set).
- API: `CompiledSpecies` has `personality`, the mean of each character axis of the species.
