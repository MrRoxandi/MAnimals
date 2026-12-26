<p align="center">
  <img src="assets/manimals-logo.webp" width="150" alt="MAnimals logo">
</p>

<h1 align="center">MAnimals</h1>

<p align="center">
  <b>Living pets and wildlife for Paper</b><br>
  Custom behaviour and models, configured in YAML.
</p>

<p align="center">
  <img alt="Paper" src="https://img.shields.io/badge/Paper-1.21.4%2B%20%7C%2026.x-0b6e99">
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-LGPL--3.0--or--later-blue"></a>
</p>

![MAnimals banner](assets/manimals-banner.webp)

[Modrinth](https://modrinth.com/project/QY8XkTGC) · [Hangar](https://hangar.papermc.io/MrRoxandi/MAnimals) · [Documentation](docs/README.md) · [Changelog](CHANGELOG.md)

**Current release: [0.2.0](https://github.com/MrRoxandi/MAnimals/releases/tag/v0.2.0)**. A tag such as `v0.2.0-beta.1` identifies a test build.

## What is MAnimals?

Start with a cat that naps under cover, runs at night and purrs beside its owner,
and a pigeon that takes flight when startled. Neither needs daily feeding.
Add [farm species](docs/configuration/species.md#optional-species) or enable
[roleplay](docs/features/roleplay.md) when they fit your server.

Under the hood the body of an animal stays a vanilla entity, so it plays nicely with the rest of
your server. [BetterModel](https://github.com/toxicity188/BetterModel) adds custom models. Every
species, behaviour and recipe is plain YAML that you can change without touching code.

## Features

### Pets and optional farm mechanics

- **Default species:** a cat with a vanilla `CAT` body and custom behaviour, and a pigeon.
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
- Animals far from players are simulated cheaply, so a big farm does not eat your tick.
- Everything an owner may want to tune lives in configuration, not in code.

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

1. Run Paper 1.21.4+ or 26.x with Java 25. Folia is [not enabled](docs/development/region-scheduling.md).
2. With the server stopped, put the MAnimals JAR in `plugins/`. The vanilla cat needs no other plugin.
   For custom models and carriers such as the pigeon, install BetterModel 3.8.0+ and
   [configure the models and client pack](docs/features/models.md).
3. Start the server. As an operator, run `/ma validate`, then `/ma spawn cat`. Look at the cat and run `/ma inspect`.
4. Edit [configuration](docs/configuration/config.md) in `plugins/MAnimals/`. Run `/ma validate` before `/ma reload`.

**Upgrading?** To keep chicken, cow, dog, drake, duck, goat, horse or sheep, copy the corresponding
[optional species files](docs/examples/optional/species/) into `plugins/MAnimals/species/` **before upgrading**.
Keep any files you have already customised. All abstract templates, tags and behaviours remain available.

Optional integrations: CraftEngine, CustomCrops, MarriageMaster, WorldGuard, RealisticSeasons,
RoseLoot, PlaceholderAPI and MiniPlaceholders.

## For developers

The [API guide](docs/api/README.md) includes a working module example. The proposed artifact
`io.github.mrroxandi:manimals-api:1.0.0` is a candidate pending review, versioned separately from the plugin.

[Contributing](CONTRIBUTING.md) · [Security reports](SECURITY.md)

## License

MAnimals is licensed under the GNU Lesser General Public License v3.0 or later. See
[LICENSE](LICENSE) and [LICENSE.GPL](LICENSE.GPL). Copyright (C) 2026 Roxandi.
