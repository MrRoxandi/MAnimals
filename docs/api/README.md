# Writing an MAnimals add-on

The API is a **1.0.0 candidate** pending human review. Its proposed tag is `api-v1.0.0`,
independent of plugin tags `v0.1.0` and `v0.1.0-beta.1`. After approval and publication,
use `compileOnly("io.github.mrroxandi:manimals-api:1.0.0")` in Gradle Kotlin DSL.
Do not bundle the API. Use the same checkout for the host and the
add-on while it is under review. The [Truffles example](../../examples/addon-truffles) builds a
module library, not a standalone Paper plugin. Run from the repository root with Java 25:

```sh
./gradlew :addon-truffles:build
```

The [build script](../../examples/addon-truffles/build.gradle.kts) uses `compileOnly` for Paper
and `:manimals-api`. The host supplies both at runtime. Keep core, built-in modules and adapters
off the add-on classpath. Tests need the API and Paper on their runtime classpath too.

## Connecting a module

The host assembles its module list before loading. `MAnimals.modules()` only lists and looks up
loaded modules; there is no public late-registration or automatic jar discovery hook. A host
integrating the example must supply a `Plugin`, its `Riding` instance and a truffle search callback to `TrufflesModule`
and include the instance in that list. Skip the example when riding is disabled.

1. Implement `AnimalModule`. Give it a unique `NamespacedId.of("truffles", "hunting")`.
   `NamespacedId.parse` expects `namespace:path` and returns null for invalid or unqualified text.
   `requires` orders dependencies; `replaces` removes another module from the load list.
2. Register types in `onLoad`. Registries freeze after all modules load. Use `onEnable` for
   listeners and services. A successful reload supplies a new `ContentSnapshot` to `onReload`;
   replace cached content there, without registering listeners again.
3. Use `onSimulate` for regular and catch-up turns. `elapsed` is game ticks, and `catchUp`
   identifies a gap. Keep live entity access on the owning entity thread. Use `Animal.id`
   for persistent identity. Release body caches in `onDematerialize`. Reserve `onForget`
   for confirmed death. See [animal lifecycle](lifecycle.md) for events and retirement.
4. Release listeners and resources in `onDisable`. Optional services such as `MAnimals.riding()`
   return null when unavailable. An empty `Animal.needs` can mean no simulation has run yet.

## Truffles: searching and decorating a controller

Set `class: truffles:hunting` on a behavior state. Once on entry, the first decision calls
`findTruffle(animal, body)` on the body's owning thread. The host chooses how to check the
site and award the item. Return `true` for `goal_done`, `false` for `goal_failed`. Handle both
events in the behavior. Keep the callback local and non-blocking.

[TrufflesModule](../../examples/addon-truffles/src/main/kotlin/truffles/TrufflesModule.kt)
listens for `ControllerResolveEvent`. It leaves an existing selection alone and selects `flying`
only for a ridden animal with the `war_flight` trait in `air`. Assign that trait only to mounts
intended to fly: a jump can also trigger `air`. A null player is valid, for example on a lead.
The last non-null result left on the event after dispatch overrides the normal selection.

`WarFlightController` removes steering while sprinting, except during landing. It delegates the
rest to the original controller. Keeping the `flying` id preserves the host's flight checks,
stamina and animations. **Decoration affects every user of `flying`**, including mounts selected
by species configuration. `RideContext` has no animal identity. Install once per riding service:
the API has no decorator removal handle. The [tests](../../examples/addon-truffles/src/test/kotlin/truffles/TrufflesModuleTest.kt)
exercise event precedence and the wrapped controller without starting a server.

## Compatibility and review

The proposed contract covers public declarations in `dev.roxandi.manimals.api` and its
subpackages, including provider interfaces implemented by add-ons. After the 1.0 freeze:

| Version | Change |
| --- | --- |
| Patch | Compatible fixes and documentation clarifications |
| Minor | Compatible additions and deprecations with a documented replacement |
| Major | Incompatible source, binary or documented behavior changes, with migration instructions |

Run `./gradlew apiCheck` to compare compiled JVM declarations with `manimals-api/api/`.
For an intentional change, run `./gradlew apiDump` separately, inspect the diff and submit
the updated baseline with the source, tests and changelog. CI checks the committed baseline;
it never updates it. A matching dump is not human approval.

Review parameter names used by Kotlin named arguments, nullability, default values, event order
and thread ownership separately. Check callers **and** implementers: adding a required interface
method can break existing providers. Before freezing, decide whether the host-only loading model
and service-wide controller decorators are sufficient for external add-ons.
