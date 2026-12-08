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

| Module            | Contents                                   |
| ----------------- | ------------------------------------------ |
| `manimals-api`    | Public API for addons                      |
| `manimals-engine` | Logic without any Minecraft dependency     |
| `manimals-core`   | Paper runtime                              |
| `manimals-plugin` | Plugin entry point and the distributed jar |

## License

MAnimals is licensed under the GNU Lesser General Public License v3.0 or later. See
[LICENSE](LICENSE) and [LICENSE.GPL](LICENSE.GPL). Copyright (C) 2026 Roxandi.
