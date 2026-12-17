# Contributing to MAnimals

For bugs, include the exact Paper, Java, BetterModel and MAnimals builds, the smallest
configuration that reproduces the problem and the expected result. Remove credentials
and player data. Report vulnerabilities [privately](SECURITY.md).

## Local checks

Use Java 25 and the Gradle wrapper (`gradlew.bat` on Windows). From the repository root:

```sh
./gradlew build koverVerify :manimals-plugin:validateContent apiCheck
./gradlew :manimals-plugin:runServer
```

Use a disposable world for gameplay checks. Follow the relevant sections of the
[manual checklist](docs/release/v0.1.md) and record what you actually tested.

## Pull requests

Keep one change per PR. Add a regression test for a bug, update the [guides](docs/README.md)
and record user-visible changes under **Unreleased** in the [changelog](CHANGELOG.md).
Include a screenshot or recording for visual changes. Include licenses for contributed assets.

Flag changes to saved data, configuration, scheduling or the public API explicitly.
Provide migration and rollback steps for persisted changes. Follow the
[API review process](docs/api/README.md#compatibility-and-review) for contract changes.
