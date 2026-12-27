# Writing an MAnimals add-on

The API is a **1.0.0 candidate** pending human review. Its proposed tag is `api-v1.0.0`,
independent of plugin tags `v0.1.0` and `v0.1.0-beta.1`. After approval and publication,
use `compileOnly("io.github.mrroxandi:manimals-api:1.0.0")` in Gradle Kotlin DSL.
Do not bundle the API. Use the same checkout for the host and the
add-on while it is under review. The [Truffles example](../../examples/addon-truffles) builds a
standalone Paper plugin with a Java entry point and a Kotlin module. Run with Java 25:

```sh
./gradlew :manimals-plugin:shadowJar :addon-truffles:build :manimals-plugin:test --tests '*StandaloneAddonTest' :manimals-api:apiCheck
```

The [build script](../../examples/addon-truffles/build.gradle.kts) uses `compileOnly` for Paper
and `:manimals-api`. The host supplies both at runtime. Keep core, built-in modules and adapters
off the add-on classpath. Install the shaded MAnimals jar and the jar from
`examples/addon-truffles/build/libs/` in `plugins/`, then restart the server.

## Choosing an integration

- **Services and events:** declare the server dependency below. In your plugin's `onEnable`,
  call `getServer().getServicesManager().load(MAnimals.class)` and handle a null result.
  Use the returned handle for queries, spawning, [profile policies](../configuration/profiles.md)
  and optional services. Register Bukkit listeners with your own plugin. A consumer needs no module.
  `api.populations()` exposes [ambient scopes, admission and flock membership](../configuration/populations.md).
  When `api.profiles()` is available, `AnimalProfiles.restrict` installs a synchronous veto.
  Close its handle on disable. Check `permits(profile, action, location)` on the location's
  owning thread before acting. A location check cannot grant a missing capability.
  For [companion grants and adoption](../features/companions.md#shops-and-population-addons),
  use `api.companions()`. Java callers can pass a qualified string such as `"manimals:cat"`
  to `grant` and read `CompanionEntry.getSpeciesId()`.
- **Content packs:** use YAML to combine existing types and behaviors. A pack that references
  a compiled state needs the plugin providing it installed at startup.
- **Compiled modules:** implement `AnimalAddon` on the main plugin class to supply a new
  capability and optionally a matching behavior state. See the [Java example](../../examples/addon-truffles/src/main/java/truffles/TrufflesPlugin.java).

In `paper-plugin.yml`:

```yaml
dependencies:
  server:
    MAnimals: {load: BEFORE, required: true, join-classpath: true}
```

## Character integration

After enable, `api.identities()` returns the identity service when companion
storage is enabled. Register a single `IdentityProvider` and close its handle
on disable. Keep the provider installed during temporary outages. Example:

```kotlin
val selections = java.util.concurrent.ConcurrentHashMap<UUID, CharacterIdentity>()
val registration = checkNotNull(api.identities()).register { account -> selections[account] }

// Each successful login or character selection, including switching back:
selections[account] = CharacterIdentity(stableCharacterId, UUID.randomUUID())
// Before logout, changing selection or revoking access:
selections.remove(account)
```

Use globally unique, permanent character UUIDs. A session UUID must stay
constant between selections. Lookups must be thread-safe, side-effect free
and nonblocking. Null or a failed lookup denies new assignments and access to
scoped animals. Unregistering restores account-only creation. Existing
character bindings survive provider removal and restart. The server stores
the character alongside the owner UUID and remembers the original buyer's
character for purchase retries. Never retry a purchase under another role.

For player menus, capture `val actor = checkNotNull(api.identities()).session(player.uniqueId)`
before queuing work. `actor.companions()` returns a `CompletionStage<CompanionRead>`
filtered for that selection. Return to the player thread, confirm the same
online `Player`, `actor.account`, permissions and `actor.current()`. Discard
stale results. Recheck `actor.allows(entry)` before display and each owner
action. This checks the companion's owner and lifecycle revision too. On
ordinary `Ownership.ownedState` rows use `actor.allows(id)` and compare
the current owner UUID and `OwnerRecord.revision` on delayed callbacks.
This is an additional character check: UUID-only animals still require the
usual owner or access checks. Reacquire the animal, verify revisions, profile,
region and `!companions.changing(id)` before mutation. Keep the original
session throughout a menu; capturing a fresh one on click loses switch detection.

For clinic or shelter custody use `Ownership.can` for the required right.
The provider's optional `custody` can approve a delegate's character only
in conjunction with an existing account or group grant. It defaults to denial.
Use [gestures and homes](../features/roleplay.md) for facility interactions.
`Companions.getOwned(UUID)` and the ownership index remain account-level
reads for trusted services and quotas.

## Connecting a module

1. Paper loads the host and dependent plugins. At the start of MAnimals enable, the host
   calls `AnimalAddon.registerModules` once per loaded add-on. Check enabled built-ins by
   qualified ID with `registration.hasBuiltin("manimals:riding")`. This checks the startup
   list only. The registration handle exposes no live services. Skip optional integrations
   when a provider is missing. Submit modules synchronously with `registration.register(module)`.
   A retained handle rejects later submissions, including from other threads.
2. Use qualified IDs, such as `truffles:hunting`. `manimals` and `minecraft` are reserved.
   The first submission owns the ID. Duplicate IDs and `replaces` are rejected. An exception
   escaping registration discards that plugin's batch. Missing or cyclic `requires` dependencies
   prevent the affected modules from loading. Use Paper dependencies for plugin order as well.
3. During module `onLoad`, register at most one `BehaviorStateType` with the module ID in
   `registries.behaviorStates`. Other registries are closed. A failed hook discards its state.
   The host freezes registries before compiling content. `api.modules().all()` lists the
   accepted modules in dependency order. `getOrigin()` gives the plugin name, plugin version,
   module ID and dependency IDs for external entries; built-ins return null.
4. Module `onEnable` runs when the owning plugin and required modules have enabled. Register
   listeners here and use Bukkit ServicesManager for live services such as profile restrictions.
   A successful reload supplies a new `ContentSnapshot` to `onReload`.
   For regular and catch-up turns use `onSimulate`; `elapsed` is in game ticks. Keep live
   entity access on the owning thread. Recheck `control().allows` before acting from your
   own listeners. Use `Animal.id` for identity. Release body caches in `onDematerialize`.
   Reserve `onForget` for confirmed death. See [animal lifecycle](lifecycle.md) for events
   and retirement. Hooks run only while the module is active. Initialize caches lazily for
   animals already loaded when your plugin enables.
5. Release resources in `onDisable`, including after a partial enable. Stopping a plugin
   stops its modules and their dependents. Registry entries and compiled policies remain
   fixed; inactive modules receive no further turns. Restart to install, remove or re-enable
   modules. Remove dependent content before uninstalling a provider.

For a Java state without lifecycle hooks, the following method registers both a capability
and a state. `parameterChoices` maps optional parameter names to accepted scalar values;
an empty map preserves free-form parameters. Unknown keys and values in a declared schema
fail validation at the YAML source. `/ma docs export` lists the registered signatures.
The host shares an immutable `params` map across animals. Keep mutable data in the
individual `BehaviorState` returned by the factory. Changing `class` or `params` on
reload exits the old instance even if the state path stays the same. The next decision
checks the profile before entering the replacement.

```java
@Override
public void registerModules(ModuleRegistration registration) {
    registration.registerState("forest:look", Set.of(), Map.of("direction", Set.of("up", "down")),
        params -> new BehaviorState() {
            public BehaviorStatus onTick(Animal animal, Mob body) {
                boolean up = body.getLocation().getPitch() < 0;
                return up == "up".equals(params.getOrDefault("direction", "up"))
                    ? BehaviorStatus.DONE : BehaviorStatus.FAILED;
            }
        });
}
```

## Truffles: searching and decorating a controller

Truffles skips registration when riding is unavailable. With riding enabled, try this
species in `species/hunter.yml`. The first decision checks for podzol directly below the
animal. It leaves the block intact and grants no item. To require a trait as well, add
`params: {trait: sniffer}` or `params: {trait: war_flight}` under `search`.

```yaml
body: {type: CAT, movement: ground}
behavior:
  regions:
    activity:
      initial: search
      states:
        search:
          class: truffles:hunting
          transitions:
            - on: goal_done -> found
            - on: goal_failed -> missed
        found: {after: 1m -> search}
        missed: {after: 1m -> search}
```

For a named profile, include the module and its dependencies in `profiles/hunter.yml`:

```yaml
capabilities:
  behavior: true
  simulation: true
  taming: true
  ownership: true
  cosmetics: true
  riding: true
  truffles:hunting: true
```

Run `/ma validate` and `/ma reload`. To select the profile, call
`api.spawner().spawnProfile(NamespacedId.of("hunter"), at, "hunter")` in Kotlin on the
location's owning thread. A refused spawn returns null. A profile without the capability skips the state
code, so provide an independent timed transition if that animal should leave `search`.
An inactive provider returns `goal_failed`. The module logs changes to hunting access
on `AnimalProfileChanged` at `FINE` level.

[TrufflesModule](../../examples/addon-truffles/src/main/kotlin/truffles/TrufflesModule.kt)
listens for `ControllerResolveEvent`. It leaves an existing selection alone and selects `flying`
only for a ridden animal with the `war_flight` trait in `air`. Assign that trait only to mounts
intended to fly: a jump can also trigger `air`. A null player is valid, for example on a lead.
The last non-null result left on the event after dispatch overrides the normal selection.

Embedded hosts can still supply `Riding`, a host plugin and a local, non-blocking
`findTruffle(animal, body)` callback to `TrufflesModule`. For these hosts,
`WarFlightController` removes steering while sprinting, except during landing. It delegates the
rest to the original controller. Keeping the `flying` id preserves the host's flight checks,
stamina and animations. **Decoration affects every user of `flying`**, including mounts selected
by species configuration. The standalone add-on skips this global decoration.
`RideContext` has no animal identity. Install once per riding service:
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
method can break existing providers.
