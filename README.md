<p align="center">
  <img src="assets/manimals-logo.webp" width="150" alt="MAnimals logo">
</p>

<h1 align="center">MAnimals</h1>

<p align="center">
  <b>Living animals for Paper</b> — from chickens and cows to horses and, one day, dragons.<br>
  Real needs, real products, real behaviour. Fully configurable in YAML.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/MAnimals/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/MAnimals/actions/workflows/build.yml/badge.svg"></a>
  <img alt="Paper" src="https://img.shields.io/badge/Paper-1.21.4%2B%20%7C%2026.x-0b6e99">
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-LGPL--3.0--or--later-blue"></a>
</p>

![MAnimals banner](assets/manimals-banner.webp)

> **Status:** active development, not released yet. The farm is playable; the features under
> [Roadmap](#roadmap) are on their way.

## What is MAnimals?

MAnimals turns vanilla animals into animals that live on your server. They get hungry and thirsty,
graze, rest, take a dust bath, sit in a nest, run from predators.
A farm stops being a pen full of mobs and becomes a place you have to look after — which is exactly
what a roleplay server needs.

Under the hood the body of an animal stays a vanilla entity, so it plays nicely with the rest of
your server. Models are drawn by [BetterModel](https://github.com/toxicity188/BetterModel), and every
species, behaviour and recipe is plain YAML that you can change without touching code.

## Features

### A living farm

- **Species out of the box:** chicken, cow, sheep, goat and duck, each with breeds.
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

### For developers

- A public API: write your own modules, needs, station types and menu tabs the same way the
  built-in ones are written.
- Built for Folia: the world is touched only on the thread of the entity or its region. Folia support itself is not tested yet.

## Roadmap

Planned, in rough order: growth stages and ageing, genetics and breeding, taming and ownership,
riding, flight and swimming, herds and predators, and a roleplay layer with passports and brands.

## Requirements

- Paper 1.21.4+ or 26.x, Java 25
- [BetterModel](https://github.com/toxicity188/BetterModel) 3.8.0+
- [zMenu](https://github.com/Maxlego08/zMenu)

Optional integrations: [CraftEngine](https://github.com/Xiao-MoMi/craft-engine) items and blocks,
[RoseLoot](https://github.com/Rosewood-Development/RoseLoot) tables,
[PlaceholderAPI](https://github.com/PlaceholderAPI/PlaceholderAPI) and
[MiniPlaceholders](https://github.com/MiniPlaceholders/MiniPlaceholders).

## Documentation

The documentation for server owners is being written and will live in [`docs/`](docs/README.md).

## License

MAnimals is licensed under the GNU Lesser General Public License v3.0 or later. See
[LICENSE](LICENSE) and [LICENSE.GPL](LICENSE.GPL). Copyright (C) 2026 Roxandi.
