<p align="center">
  <img src="assets/manimals-logo.webp" width="150" alt="MAnimals logo">
</p>

<h1 align="center">MAnimals</h1>

<p align="center">
  Living animals for Paper, from bees and chickens to horses and dragons.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/MAnimals/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/MAnimals/actions/workflows/build.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-LGPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-25-orange">
</p>

![MAnimals banner](assets/manimals-banner.webp)

> **Status:** project skeleton. There are no gameplay features yet and nothing has been released.

## What it will be

An animal engine for Paper. The body of an animal is a vanilla entity,
[BetterModel](https://github.com/toxicity188/BetterModel) draws the model, behaviour is
described in YAML, and features are modules on an open API.

## Requirements

- Java 25
- Paper 1.21.4+ or 26.x
- [BetterModel](https://github.com/toxicity188/BetterModel) 3.8.0+
- [zMenu](https://github.com/Maxlego08/zMenu)

## Building

```bash
./gradlew build
```

The plugin jar is written to `manimals-plugin/build/libs/`.

### Running a test server

```bash
./gradlew :manimals-plugin:runServer
```

This starts Paper 1.21.11 with the plugin in `run/`. Before the first start, put these jars into
`run/plugins/`:

- `bettermodel-<version>-paper.jar` from the [BetterModel releases](https://github.com/toxicity188/BetterModel/releases) (3.8.0+)
- `zMenu-<version>.jar` from the [zMenu releases](https://github.com/Maxlego08/zMenu/releases)

The first start stops until you accept the [Minecraft EULA](https://aka.ms/MinecraftEULA) in `run/eula.txt`.

| Module                         | Contents                                   |
| ------------------------------ | ------------------------------------------ |
| `manimals-api`                 | Public API for addons                      |
| `manimals-engine`              | Logic without any Minecraft dependency     |
| `manimals-core`                | Paper runtime                              |
| `manimals-modules`             | Built-in features, written against the API |
| `manimals-adapter-bettermodel` | Models through BetterModel                 |
| `manimals-adapter-zmenu`       | Menus through zMenu                        |
| `manimals-plugin`              | Plugin entry point and the distributed jar |
| `manimals-testkit`             | Shared test helpers                        |
| `manimals-architecture-tests`  | Rules on module boundaries                 |
| `manimals-benchmarks`          | Benchmarks                                 |

## License

MAnimals is licensed under the GNU Lesser General Public License v3.0 or later. See
[LICENSE](LICENSE) and [LICENSE.GPL](LICENSE.GPL). Copyright (C) 2026 Roxandi.
