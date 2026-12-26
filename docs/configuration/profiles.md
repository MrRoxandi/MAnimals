# Individual profiles

Two cats can use the same species and behavior while only one accepts pet commands.
The species supplies the body, diet, behavior handlers and biological abilities.
A profile selects which mechanics an individual can use. Server-wide
[module switches](modules.md), permissions, ownership, location restrictions and
the current state of the animal still apply.

## Upgrade and installation

Back up the worlds and database before upgrading. The first save of a version 9
individual writes version 10 with `manimals:profile` set to `legacy` inside
`manimals:individual`. The UUID, owner, variant, inventory and module data stay
with the animal. Old spawn calls also select `legacy`. It keeps the server's
existing mechanics and thresholds. The `modules` list in species YAML remains
metadata; an unknown reference can produce a warning.

The [starter cat](../features/companions.md) uses the bundled `companion` profile.
To customize it or install another example, copy the desired files into `plugins/MAnimals/profiles/`:

| Example | Behavior |
| --- | --- |
| [companion.yml](profiles/companion.yml) | Persistent, safe, owner-prioritized. Starting trust 10 suffices for petting, play, follow, stay, sit, home and the whistle where supported. Optional [gestures](../features/roleplay.md) require enabled modules. |
| [stray.yml](../examples/optional/profiles/stray.yml) | Ephemeral native cat with adoption enabled. See the [market example](populations.md#add-a-market-and-a-farm). |
| [ambient.yml](../examples/optional/profiles/ambient.yml) | The square's ephemeral birds use behavior, animation and simulation, with visual forage and no taming or card. |
| [farm.yml](../examples/optional/profiles/farm.yml) | Persistent, full forage, needs, genetics, breeding, products and normal damage where the species supports them. |

The [alternate ambient example](profiles/ambient.yml) enables herd and personality and omits
simulation. Both files define `ambient`. Choose one; use the table's version for the square.

Run `/ma validate` to inspect the effective capabilities, then `/ma reload`.
Installing a file does not activate a species, spawn bodies or convert existing
animals. Staff can select a profile with [the spawn command](../administration/commands.md#spawning),
for example `/ma spawn cow holstein --profile farm` after installing the [dairy cow files](../features/farm.md#dairy-cow).
Omitting `--profile` selects `legacy`. A malformed profile rejects
the entire reload. Removing a file freezes its animals until the profile returns.
Changing a profile to `ephemeral` also freezes bodies with saved ownership,
cargo, equipment or breeding records. Restore a persistent profile to resume them.
Disabling a capability leaves its saved state dormant. A confirmed death still
cleans up ownership and cargo, including for a frozen animal.

## File format

The file name supplies the ID. An optional `id` must match it. `legacy` is
reserved. A pack may provide a namespaced profile. Optional `species` is a
nonempty list of allowed species IDs, for example `species: [cat, farm:pony]`.
Omit it to allow any species. Profiles do not inherit from one another.

`capabilities` is a required map of boolean switches. Omitted entries are off.
Use built-in module names or registered addon IDs, including the namespace for
addons. Include dependencies explicitly: enable `ownership` and `taming`
together, add `behavior` for `pet`, `genetics` for `reproduction` and `needs` for `products`.
Enable `simulation` for module turns. A globally unavailable implementation
or dependency stays unavailable. The behavior of an animal can still run
without simulation. On named profiles unhandled right clicks are cancelled
so vanilla interactions cannot bypass the selected mechanics.

| Setting | Meaning |
| --- | --- |
| `lifecycle` | `persistent` by default. `ephemeral` marks a population candidate and excludes ownership, breeding and cargo. It schedules no removal. |
| `policies.damage` | `normal` by default. `safe` blocks incoming damage and attacks. It does not resurrect a dead animal. |
| `policies.forage` | `visual-forage` by default for named profiles. Approach and look without consuming ground items, changing blocks, using station supplies or editing crops. `full` enables real forage subject to restrictions. Hand feeding has its own switch. |
| `policies.lod` | `distance` by default. `owner` promotes an owner within the simple radius to full detail. `crowd` caps detail at simple. The tick budget still applies. |
| `policies.offline-simulation` | `simulate` by default. `paused` skips unloaded catch-up and pauses turns while the bound owner is offline. |
| `policies.start-trust` | Initial trust on taming, 0–100. Does not rewrite existing bonds. |
| `policies.command-trust` | Map of `follow`, `stay`, `sit`, `home`, `guard`, `pet`, `play` to thresholds, 0–100. The first five inherit server settings when omitted. `pet` and `play` require explicit thresholds. Each command needs a live handler. |
| `policies.summon` | `disabled` by default for named profiles. `same-world-safe` allows manual recall of a loaded body subject to access, trust, range, cooldown, landing checks and vetoes. |
| `policies.whistle-trust` | Recall threshold, 0–100. Defaults to the server's whistle setting. |
| `policies.max-active-per-owner` | Positive cap applied to all active companions of this owner when admitting an animal under this profile. Unloaded bodies and pending activations reserve a slot. The ordinary ownership limit counts the whole collection separately. |
| `policies.departure` | `stay` by default. `dismiss` attempts to save and remove the loaded companion when the player quits or changes worlds. A failed dismissal keeps the slot reserved. |
| `policies.recovery-ticks` | Positive game ticks before a dead companion can be activated again. Omit for permanent death. Changing this value never revives a deceased entry. |
| `policies.adoption` | `deny` by default. Set `allow` on the **source** profile to permit adoption of a nearby unowned animal, including an ephemeral stray. |

Collection destinations require a persistent profile with `behavior`, `pet`, `taming`,
`ownership`, `max-active-per-owner` and `summon: same-world-safe`. The bundled profile
sets the active cap to one, dismisses on departure and uses 1200 recovery ticks.
Enabling adoption on a stray does not give it a permanent owner until adoption succeeds.

## Addons

On the location thread use `services.spawner().spawnProfile(species, at, "companion")`.
The result is nullable. Newborns and fertile eggs carry the dam's profile ID;
an incompatible offspring species cannot spawn under that profile.
Spawning a profile alone creates no collection entry. Use `services.companions()`
for grants, adoption and transfers. Managed animals reject generic profile changes.

On the animal thread fetch `services.animals().loaded(id)` immediately before
`services.profiles()?.change(animal, "companion")`. Authorize the actor first.
The operation rejects stale profiles, missing or incompatible content, busy
bodies and persistent-to-ephemeral changes. It preserves identity and ownership.
`AnimalProfileChanged` reports a committed explicit transition once. Reload and
restore do not send this event. A compatible reload keeps the running behavior
state and invalidates pending commands, including queued console effects.

Use the immutable `Animal.profile` for display. Recheck `control().allows` on
the live ID before mutating state, especially after callbacks. `readData` is
also available to cleanup code and does not imply permission to act.
For effects such as birth, `reserveData` replaces an existing section before
calling the delivery code. Return `false` on cancellation to restore the previous
record while the animal remains loaded. A newer write by a listener takes priority.

Register a synchronous veto with `profiles()?.restrict(...)` and close its
registration on disable. Test `permits` at the location of the action. A veto
can narrow access for spawn, profile changes, entry, flight, harm, edits,
model visibility or recall. The SPI does not install a region provider.

Lifecycle hooks, collection admission and recovery can use the profile ID and
owner limit. Population code must verify lifecycle, ownership and saved cargo
before retirement. Gesture, home and presentation integrations should resolve
the current profile and recheck access on each action.
