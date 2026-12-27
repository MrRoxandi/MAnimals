<p align="center">
  <img src="assets/manimals-logo.webp" width="150" alt="MAnimals logo">
</p>

<h1 align="center">MAnimals</h1>

<p align="center">
  <b>Living creatures for Minecraft.</b><br>
  Companions, wildlife and farming, powered by one configurable animal engine.
</p>

<p align="center">
  <img alt="Paper" src="https://img.shields.io/badge/Paper-1.21.4%2B%20%7C%2026.x-0b6e99">
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-LGPL--3.0--or--later-blue"></a>
</p>

![MAnimals banner](assets/manimals-banner.webp)

[Modrinth](https://modrinth.com/project/QY8XkTGC) · [Hangar](https://hangar.papermc.io/MrRoxandi/MAnimals) · [Documentation](docs/README.md) · [Changelog](CHANGELOG.md)

**Guide version: 0.3.0** · [Latest release](https://github.com/MrRoxandi/MAnimals/releases/latest)

## What is MAnimals?

MAnimals is a Paper plugin. Each animal has a native entity, a species defined in YAML and
an individual [profile](docs/configuration/profiles.md). These three setups can share one server:

- **[Companions](docs/features/companions.md):** claim a vanilla cat, name it, play with it and
  bring it back from your collection. The starter needs no custom assets or daily feeding.
- **[Living cities](docs/configuration/populations.md):** add a shared flock to a square and an
  adoptable stray to a market. The pigeon needs BetterModel, four model files and a client pack.
- **[Farming and roleplay](docs/features/farm.md):** add dairy cows with inherited traits, needs
  and milk production. Enable [roleplay](docs/features/roleplay.md) separately for gestures and passports.

## Features

### Pets and optional farm mechanics

- **Bundled species:** cat and pigeon. Automatic populations are off until you install an area.
- **Needs:** hunger, thirst and energy with realism presets, from relaxed to hardcore. A neglected
  animal loses weight, health and, in the end, its life.
- **Feeding:** rations and favourite food, with food quality that matters. Animals graze, eat dropped
  food and take it from feeders.
- **Products with quality:** eggs into a nest, milk with a bucket, wool with shears. The quality of a
  product depends on how well the animal is kept and is written onto the item.
- **Stations:** feeders, drinkers, nests, stalls and coops. Animals find them on their own, and a
  stall gets dirty until somebody cleans it.
- **Death and loot:** causes of death, custom drops per species, and optional RoseLoot tables.

### Behaviour you can read

- Behaviour is a state machine written in YAML: moods, emotions, character and herd instincts
  decide what an animal does next.
- [Simulation settings](docs/configuration/config.md) control update frequency and work limits.
- `/ma docs export` generates a behavior reference from the server's registries.

### For players and admins

- An **animal card** (a menu on Shift + right click) with needs, weight, health and mood.
- An optional **nameplate** over animals for a sneaking player.
- **Translations:** English and Russian included, the client language is respected.
- **Placeholders** for PlaceholderAPI and MiniPlaceholders.
- `/ma` commands to spawn, inspect, debug and reload without a restart.

### Beyond the farm

- Breed animals with [inherited traits](docs/features/genetics.md) and care for them as they grow.
- [Earn trust](docs/features/taming.md) and share access. Optional roleplay adds passport transfers.
- Equip [cosmetics](docs/features/cosmetics.md), train working animals and configure [riding and flight](docs/features/riding.md).
  A flying drake needs custom models and a trusted adult mount.
- Add species and behaviors with [content packs](docs/configuration/packs.md).

## Quick start

**Existing server?** Read [upgrade, backup and rollback](docs/administration/upgrade.md) before
replacing the jar. Keep your [optional species](docs/configuration/species.md#optional-species)
and merge changes to edited language, behavior and profile files by hand.

1. Use Java 25 and Paper 1.21.4+ or 26.x. Folia is [not enabled](docs/development/region-scheduling.md).
   Download `MAnimals-0.3.0.jar` from [GitHub Releases](https://github.com/MrRoxandi/MAnimals/releases).
   To build it yourself, run `./gradlew :manimals-plugin:shadowJar` (`gradlew.bat` on Windows)
   and find the jar in `manimals-plugin/build/libs/`.
2. With the server stopped, put `MAnimals-0.3.0.jar` in `plugins/`. Remove any older MAnimals jar.
   Start Paper. The starter cat works with MAnimals alone and a vanilla client.
3. As an operator, run `/ma doctor` and `/ma validate --profile companion`. On a fresh install,
   expect no populations and `unhandled=[]` for `manimals:cat`. Without BetterModel, the pigeon
   reports `BACKEND_UNAVAILABLE`. Optional RP capabilities can also be unavailable.
   You can still claim the cat and use `pet` and `play`.
4. As a player, run `/animals starter`, then `/animals pets`. Copy the dismissed cat's UUID
   and use it in place of `<id>`. Stand on clear, solid ground and run `/animals activate <id>`.
5. Run `/animals name <id> Miso` and `/animals command <id> pet`. Wait for the response,
   then try `/animals command <id> play`. Open `/animals collection` or
   [try the remaining orders](docs/features/companions.md#first-cat).

### Add a city or farm

Copy only the files for the setups you want from [optional examples](docs/examples/optional/)
to the same subdirectories under `plugins/MAnimals/`. Edit the world, anchors and surfaces
before enabling an area. Run `/ma validate`, then `/ma reload` after a successful check.

| Setup | Files | Check |
| --- | --- | --- |
| [Pigeon square](docs/configuration/populations.md#try-a-square) | `profiles/ambient.yml`, `populations/city_square.yml` | Install BetterModel 3.8.0+, the [four pigeon models](docs/models/) and [combined client pack](docs/features/models.md#client-pack). Run `/ma population preview city_square`. |
| [Market cat](docs/configuration/populations.md#add-a-market-and-a-farm) | `profiles/stray.yml`, `populations/market.yml` | `/ma population inspect market` shows a limit of one native cat. |
| [Dairy cow](docs/features/farm.md) | `profiles/farm.yml`, `species/cow.yml` | After reload, stand in the pen and run `/ma spawn cow holstein --profile farm`. Check the returned UUID with `/ma profile inspect <uuid>`. Omitting `--profile` selects `legacy`. |

Optional integrations: CraftEngine, CustomCrops, MarriageMaster, WorldGuard, RealisticSeasons,
RoseLoot, PlaceholderAPI and MiniPlaceholders.

## For developers

The [API guide](docs/api/README.md) includes a working module example. The proposed artifact
`io.github.mrroxandi:manimals-api:1.0.0` is a candidate pending review, versioned separately from the plugin.

[Contributing](CONTRIBUTING.md) · [Security reports](SECURITY.md)

## License

MAnimals is licensed under the GNU Lesser General Public License v3.0 or later. See
[LICENSE](LICENSE) and [LICENSE.GPL](LICENSE.GPL). Copyright (C) 2026 Roxandi.
