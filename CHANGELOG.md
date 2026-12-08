# Changelog

All notable changes to MAnimals are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[semantic versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Project skeleton: Gradle modules, CI and release workflows.
- All base modules, shared build conventions, ktlint, detekt and Kover.
- The plugin loads the Kotlin standard library through Paper and logs its version on enable.
- Config engine: templates (`extends`, `abstract`), parameters (`${name}`), merge operators (`key+`, `key-`,
  `key!`, `~`, `"*1.5"`), realism preset multipliers and content pack patches. The plugin does not load configs yet.
- Example template `ungulate`, so the example horse can be built.
