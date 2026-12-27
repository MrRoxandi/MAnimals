# Commands to a tame animal

`/animals command <animal>` lists the commands you can request now. Use
`/animals command <animal> <name>` to queue one. Managers can target a loaded animal by UUID.
The animal must have an owner, be awake, have enough trust and have a matching handler
in its current behavior. Only players with `manage` access can give commands.
Stay connected in the animal's world with `manimals.animals` and the same
character selected until the order takes effect. Reconnecting cancels a
pending order. For non-legacy profiles, the animal's region must also allow
changes. These checks apply to owners and delegated managers.

| Command | Default trust | What the animal does |
|---------|---------------|----------------------|
| `follow` | 20 | follows its owner |
| `stay` | 20 | stands still |
| `sit` | 20 | sits |
| `home` | 50 | walks to the nearest stall on `legacy`; otherwise the owner needs a [personal home](companions.md#home-and-travel) (starter trust 10) |
| `guard` | 50 | stays still; [working dogs](workers.md) can also bark |

**Queued** means the next behavior decision will consider the command. Each animal takes
one pending command at a time. Wait for the next decision before trying again. A guard,
cooldown or higher-priority transition can prevent execution. A change of owner, lost
access, insufficient trust, unloading or a behavior reload can invalidate a pending order.
Even an executed `follow` or `home` transition can fail to reach its destination.

```yaml
pet:
  commands:
    guard: 70   # trust from 0 to 100; a wrong value keeps the default
```

The `pet` template (included in `ungulate`) receives `command{name=...}`. Custom behaviors
can also use a region interrupt, an active state's transition or a top-level trigger.
For example, this interrupt adds `stay` to a region with a `rest` state:

```yaml
interrupts:
  - on: command{name=stay} -> ^rest
```

For commands queued through `Pet`, regions get a turn in declaration order. The first
region that takes a matching transition consumes the command. If none does, top-level
triggers get a turn in declaration order. The first trigger that runs or schedules an
action consumes the command and finishes its action list. A false condition with no
fallback or an empty chance branch lets the next trigger try. If every handler skips
the command, the ticket reports `FAILED_IGNORED`.

Ordinary events sent through `AnimalControl.emit`, including raw `command` events,
still broadcast to all regions. An unrelated `signal{name=stay}` does not enable `stay`.
The five names above are the legacy commands. The bundled `companion` profile
also enables `pet` and `play` at trust 10. The cat follows at distance 3 and
speed 1.0. Petting requests a purr through the ordinary command queue.
The menu sends a single order and does not invoke an RP gesture.

Server files override the bundled YAML at the same path. If an order is
missing, check trust, the current state, a safe home for `home`, and any
pending order. Compare `profiles/companion.yml` (`policies.command-trust`)
and `behaviors/house_cat.yml` with the bundled files. Merge the `pet` and
`play` interrupts and target states you want. Keep `extends: [base/animal, pet]`
and the `pet` template's `go_home` goal `move_to{target=home}`. Run
`/ma validate` and `/ma reload`, then check `/animals command <id>` again.
The `pet` template also reacts to `owner_join` with excitement; `owner_leave` is sent when
the owner goes away. Behaviors can use `trust`, `owner_online`, `owner_near(r)` and `@owner`.

### Add-ons

On the animal's thread, use `Pet.available(animal, playerId)` and `Pet.submit(animal, playerId, name)`.
`Rejected.reason` explains why nothing was queued. Keep the `Accepted` ticket with its
`commandId` and read `execution` on a later tick. The built-in service reports `PENDING`,
then `EXECUTED` (a transition started or a reaction ran), `FAILED_IGNORED` (no handler fired),
`FAILED_STALE` (the request became invalid) or `FAILED_ERROR` (the decision failed).
Legacy providers may return `UNTRACKED`. The original `Pet.command` returns true for admission.

The host publishes `AnimalCommandAccepted` once for a tracked order and
`AnimalCommandCompleted` once with its final execution status. Match `commandId`;
`id` is the animal ID. The player ID is present for `Pet.submit`. Both observations
run on the animal thread. The ticket stays pending during the asynchronous decision.
The host checks authorization again before applying state changes and actions.
Rejected orders and raw behavior events produce neither event.
