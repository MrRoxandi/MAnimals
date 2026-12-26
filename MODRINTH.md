# MAnimals

**Living animals for Paper.** Chickens, cows, sheep, goats and ducks that get hungry and thirsty, graze,
rest, sit in nests and run from predators. Real needs, real products, real behaviour, and all of it is
plain YAML you can change.

MAnimals is built for roleplay and survival servers where a farm should be a place you look after, not
a pen full of mobs.

Breed animals with inherited traits, tame them, share access and transfer ownership with passports.
Content packs can add species, custom equipment and mounts. Flying drakes require additional models.

## Features

### A living farm

- **Farm species:** chicken, cow, sheep, goat and duck, each with breeds.
- **Needs:** hunger, thirst and energy, with realism presets from relaxed to hardcore. A neglected animal
  loses weight, health and, in the end, its life.
- **Feeding:** rations, favourite food and food quality that matters. Animals graze, eat dropped food and
  take it from feeders.
- **Products with quality:** eggs into a nest, milk with a bucket, wool with shears. The quality depends on
  how well the animal is kept and is written onto the item.
- **Stations:** feeders, drinkers, nests, stalls and coops. Animals find them on their own, and a stall
  gets dirty until somebody cleans it.
- **Behaviour:** moods, emotions, character and herd instincts. Hens take a dust bath, sit in a nest and
  roost at night.
- **Death and loot:** causes of death and your own drops per species, with optional RoseLoot tables.

### For players and admins

- An **animal card** on Shift + right click with the needs, weight, health and mood of the animal.
- An optional **nameplate** over animals for a sneaking player.
- **English and Russian** out of the box, and the language of the client is respected.
- **PlaceholderAPI and MiniPlaceholders** support.
- `/ma` commands to spawn, inspect, debug and reload without a restart.
- Animals far from players are simulated cheaply, so a big farm does not eat your tick.

### For developers

- API 1.0.0 candidate (pending review): write your own modules, needs, station types and menu tabs the same way the built-in ones
  are written.
- Behaviour, species, templates and tags are YAML files, with diagnostics that point to the line.

## Installation

1. Install the requirements below.
2. Put `MAnimals-<version>.jar` into `plugins/` and start the server.
3. Spawn an animal with `/ma spawn cow` and watch it for a while.

Edit the files in `plugins/MAnimals/` and apply them with `/ma reload`.

## Requirements

- Paper 1.21.4+ or 26.x, Java 25
- The vanilla cat works with MAnimals alone. Custom models and carrier species such as the pigeon
  need [BetterModel](https://modrinth.com/plugin/bettermodel) 3.8.0+, model files and a configured client pack.

Optional: CustomCrops, MarriageMaster, WorldGuard, RealisticSeasons, CraftEngine (items and blocks), RoseLoot (loot tables), PlaceholderAPI, MiniPlaceholders.

## Commands and permissions

| Command | Permission | What it does |
| --- | --- | --- |
| `/ma spawn <species> [breed]` | `manimals.admin.spawn` | Spawns an animal |
| `/ma inspect` | `manimals.admin.inspect` | Shows everything about the animal you look at |
| `/ma reload` | `manimals.admin.reload` | Reloads the content |
| `/ma validate` | `manimals.admin.validate` | Checks the content and reports problems |
| `/ma debug`, `/ma behavior`, `/ma time` | `manimals.admin.debug`, `.behavior`, `.time` | Debugging tools |

`manimals.admin.*` gives all of them; they are for operators by default.

## License

LGPL-3.0-or-later.
