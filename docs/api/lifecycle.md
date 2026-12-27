# Animal lifecycle

The animal ID survives a change of body. `bodyId` identifies the particular Bukkit entity.
Lifecycle notifications carry immutable IDs and values. The host calls listeners on the
owning thread. Schedule world work there and reacquire live state after callbacks.

## Creating an animal

Call the spawner on the destination thread. `AnimalSpawnRequest.spawn` describes the
proposed animal ID, species, breed, profile ID, world ID, coordinates and source (`API`,
`COMMAND` or `OFFSPRING`). Cancel the request to veto it. The host resolves current content
and checks location restrictions after this event. Paper can still cancel the native spawn.

For each request, observe `AnimalSpawned` with the body UUID or `AnimalSpawnFailed`
with `INVALID`, `VETO`, `DENIED`, `STALE`, `CANCELLED` or `ERROR`. Match by `spawn.id`.
These final events cannot be cancelled. A server may activate the body during creation,
so `AnimalMaterialized` can precede `AnimalSpawned`. A restored body receives no spawn events.

`services.modelReadiness()` returns the current presentation service, or null if the host supplies none.
On the destination thread, `check(species, breed, viewerId)` considers the starting stage and
all natural colour options. `check(animal, viewerId)` checks the actual stage, variant and skin.
`ModelStatus.available` accepts `READY` and `VANILLA`. For a carrier, require `READY`.
For native bodies, `check` returns `VANILLA` while any online player lacks confirmation,
even when the individual viewer has loaded the pack.
Use `pack(viewerId)` from any thread to query client evidence alone. The server checks
the selected assets and a [nearby confirmed viewer](../features/models.md#client-pack)
again at admission. A check reserves nothing. Always handle a null spawn.

Model backends can implement `refreshViewers(tracker, ready)` to retry skipped displays
for confirmed viewers on the owning thread. Keep existing viewers and animations intact.
The default implementation does nothing.

Live birth reserves the pregnancy before the request. `spawnOffspringIf` rechecks the
dam's body, profile and reserved record before creation. Explicit refusal allows retry
while the original reservation is still loaded. A successful spawn consumes the pregnancy
even if a listener changes the dam before `AnimalBirthEvent`.

## Binding a body

| Module callback | Bukkit observation | When |
| --- | --- | --- |
| `onMaterialize` | `AnimalMaterialized` | `SPAWN`, `RESTORE` or `THAW`, after activation and any catch-up |
| `onDematerialize` | `AnimalDematerialized` | `UNLOAD`, `REMOVE`, `FREEZE`, `SHUTDOWN`, `DEATH` or `RETIRE` |
| `onRetire` | `AnimalRetired` | Explicit removal of eligible temporary fauna |
| `onForget` | Existing death handling | Confirmed death, including frozen animals |

These are observations. Check capabilities before taking gameplay actions. Use lazy
initialization for state needed in catch-up. Clear transient data by animal ID on
dematerialization. In `onCheckpoint` flush cached progress to your own data section
with `control().writeData`. This runs before periodic saves, transfers, freeze and
unload. On a recoverable companion death, the host also checkpoints the active body's
modules after death listeners run and before copying the recovery snapshot. Do not
restore dropped cargo or trigger a nested save. Keep permanent owner and journal data intact.
Release remaining resources in `onDisable`.

When MAnimals stops first, active modules receive a final checkpoint and
dematerialization for each active body the shutdown thread owns. Modules then stop
in reverse dependency order for add-ons. If your plugin or a dependency stops first,
there is no final checkpoint for your module. For progress that must survive either
order, call `control().writeData` on the owning thread whenever it changes and check
the return value. This updates the live animal for the next save. If the shutdown
thread lacks ownership, only the last persisted checkpoint is available.

`AnimalMaterialized` precedes the module hooks. If a listener or hook ends the binding,
the host skips remaining activation hooks and runs cleanup after the callback returns.
Make cleanup safe even if a module only ran during catch-up.

Repeated notifications for the same binding and compatible reloads produce no extra
pair. Missing content freezes the animal. Unloading an already frozen body produces no
second dematerialization. Restoring content activates it once. Profile changes have their
own `AnimalProfileChanged` notification. During a profile change or checkpoint,
`profiles().change` returns `false` for a nested change on the same animal.

The change commits when the host saves the destination profile ID on the body.
An unload or a policy replacement during the source checkpoint aborts the change.
After commit, a reload or unload during the destination checkpoint still yields
`true` and one `AnimalProfileChanged`. Its `current` snapshot reflects any reload
of the destination policy on that binding. Reacquire the animal before acting.

## Explicit retirement

`services.animals().retire(id)` returns a `CompletionStage<RetirementResult>` and may be
called from any thread. Never wait on a server thread. Check visibility and population
policy before calling. The host never loads a chunk for this operation. It checks owner
and journal records asynchronously and rechecks the same binding on its owning thread.

- `RETIRED`: the ephemeral body was removed without death, drops or a death journal entry.
- `PROTECTED`: the animal is persistent, busy, named, tamed, leashed, mounted, recently
  interacted with or hurt, or has inventory, equipment, a saddle or saved module data.
  An owner or journal record, a concurrent write to either, or a second pending
  retirement request also protects the animal.
- `UNAVAILABLE`: the binding is gone, frozen or stale, the check failed (including
  unreadable owner records), or the provider does not support retirement.

Handle exceptional completion as a failed operation. Completion has no guaranteed thread.
An unload invalidates pending work even when the same animal immediately comes back.
The interaction and damage grace period uses `behavior.threat_memory` in server ticks
(at least one tick) for the current binding. Visibility and distance remain the caller's responsibility.
