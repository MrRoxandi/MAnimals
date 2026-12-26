# MAnimals

**Living creatures for Minecraft. Companions, wildlife and farming, powered by one configurable animal engine.**

**Latest published release: 0.2.0.** The following walkthrough is for the **0.3.0 source build**.

## One server, three ways to play

- **Companions.** Claim a cat, name it, play with it and call it back from your collection.
  The starter uses a vanilla cat and works without a resource pack or daily feeding.
- **Living cities.** Share a flock of pigeons between visitors to a square. Watch the birds
  scatter and return to their roosts. Add an adoptable stray cat to a market.
- **Farming and roleplay.** Raise dairy cows with inherited traits, stock feeders and collect
  milk. Enable optional roleplay features for gestures, animal memory and passports.

The jar includes cat and pigeon definitions. City areas and livestock are optional YAML
examples. Profiles let a companion, a wild animal and a farm animal follow different rules.
English and Russian messages are included.

## First cat on 0.3.0

1. Stop Paper, put `MAnimals-0.3.0.jar` in `plugins/` and start the server.
2. As staff, run `/ma doctor` and `/ma validate --profile companion`. A missing model backend
   for pigeons does not prevent the native cat from working.
3. Run `/animals starter`, then `/animals pets`. Replace `<id>` with the cat's UUID.
   Stand on clear ground and use `/animals activate <id>`.
4. Try `/animals name <id> Miso` and `/animals command <id> pet`. Wait for the response,
   then try `/animals command <id> play` or open `/animals collection`.

Players have `manimals.animals` and `manimals.starter` by default. Each player UUID can claim one starter.

## Optional recipes

Copy files from `docs/examples/optional/` to the matching folders in `plugins/MAnimals/`.
Set area worlds, anchors and surfaces for your map. Run `/ma validate` before `/ma reload`.

- **Square:** `profiles/ambient.yml` and `populations/city_square.yml`. Install all four
  pigeon models from `docs/models/` in BetterModel. Distribute a combined client pack through
  your provider and set `model_readiness.pack_id` to its UUID. A nearby player must load that
  pack successfully. Use `/ma population preview city_square` to check admission.
- **Market:** `profiles/stray.yml` and `populations/market.yml`. The stray uses a native cat.
- **Farm:** `species/cow.yml` and `profiles/farm.yml`. In the pen, run
  `/ma spawn cow holstein --profile farm`. Omitting `--profile` selects `legacy`.

**Upgrading from 0.2.0?** Stop the server and back up your worlds, database and full plugin
folder together. Server YAML replaces bundled files at the same path. Compare edited files
with the jar's `content/` directory and merge new language keys and behavior handlers by hand.

## Requirements

- Paper 1.21.4+ or 26.x, Java 25
- The vanilla cat works with MAnimals alone. Custom models and carrier species such as the pigeon
  need [BetterModel](https://modrinth.com/plugin/bettermodel) 3.8.0+, model files and a configured client pack.

Optional: CustomCrops, MarriageMaster, WorldGuard, RealisticSeasons, CraftEngine (items and blocks), RoseLoot (loot tables), PlaceholderAPI, MiniPlaceholders.

## Commands and permissions

| Command | Permission | What it does |
| --- | --- | --- |
| `/ma spawn <species> [breed] [gene=value…] [--profile id] [--at world,x,y,z]` | `manimals.admin.spawn` | Spawns an animal with a loaded profile |
| `/ma doctor` | `manimals.admin.doctor` | Checks live modules, providers, client pack and owner index |
| `/ma explain <uuid>` | `manimals.admin.explain` | Shows live behavior and command handlers |
| `/ma population preview <area>` | `manimals.admin.population` | Checks an area without spawning |
| `/ma reload` | `manimals.admin.reload` | Reloads the content |
| `/ma validate --profile [id]` | `manimals.admin.validate` | Checks pending content, capabilities, assets and handlers |
| `/ma docs export` | `manimals.admin.docs` | Generates a behavior and capability reference from server registries |

`manimals.admin.*` gives all of them; they are for operators by default.

For addon authors, API 1.0.0 is a candidate pending review and is versioned independently.

## License

LGPL-3.0-or-later.
