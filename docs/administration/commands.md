# Commands

MAnimals registers `/ma` through Cloud on Paper 1.21.4 and newer. All commands need the permission
`manimals.admin`, or the matching `manimals.admin.<command>` (`reload`, `validate`, `spawn`, `inspect`, `debug`,
`behavior`, `time`, `pack`, `schema`, `docs`, `new`, `lang`, `preview`, `cosmetic`, `doctor`, `profile`,
`population`, `explain`). `manimals.admin.*` grants all of them;
the console always has every permission.

The arguments are plain text after `/ma`; a quoted piece stays together. A command that cannot do what it was asked
says why instead of doing something else.

To grant a [companion](../features/companions.md), use
`/animals grant <player> <species> <key> [profile]` with `manimals.animals` and
`manimals.admin.grant`. The player must be online. Use the same key to retry a grant.

## Inspection and content

```text
/ma reload
/ma validate [species]
/ma validate --profile [id]
/ma doctor
/ma profile inspect <uuid>
/ma explain <uuid>
```

`reload` builds the content again and keeps the old content on an error. `validate` runs the same checks without
publishing anything. Both list every error and warning with its file and line. With `species`, `validate` also says
whether that species compiles from the files currently on disk.

`validate --profile` adds effective policy, source positions and command handlers for
each profile. Supply an ID such as `companion` to narrow those details. All files still compile.
An `unhandled` command has no matching transition or nonempty reaction in that behavior or stage.
The profile must explicitly set trust thresholds for `pet` and `play` to include them in this check. A handler can still
depend on the current state, guards, access, trust or a home assignment.
The compiler rejects missing transition targets, incompatible capabilities and unknown IDs.
The report also identifies server files that replace packaged defaults and missing language keys.
See [upgrading](upgrade.md) before merging changes.

Compare **configured** module switches on disk with **active** implementations and capabilities.
An enabled switch cannot supply a missing dependency. Restart to apply changed switches.
Provider lists show registered IDs; `[]` means no registration. `identities=account` uses
player accounts and `identities=registered` indicates a character provider. The validation report checks
pending asset names against the current backend. Assets in an uninstalled pack can still be missing.

`doctor` shows the live revision, registered modules, providers, client pack evidence and ownership index.
An add-on stays registered if it fails to enable or its plugin stops. Check the server log for startup failures.
`profile inspect` accepts the permanent animal UUID or its current entity UUID. `explain` adds
live behavior paths, handlers, owner, trust, presentation and index evidence. Both look only
at already bound animals. An absent binding can mean unloaded, frozen or stored.
Use the permanent UUID to check pending recovery for an absent body.

- `owners_index: AVAILABLE` means the writer is available. It cannot certify every database row.
- `STALE` identifies a pending change for that animal. `pending` counts journaled changes
  awaiting confirmation. `UNAVAILABLE` includes startup, an absent database or outstanding recovery.
  `RECOVERY_FAILED` needs investigation. Check logs and [recovery files](../features/ownership.md#limits-and-the-index).
  These commands never replay writes or delete records.
- `BACKEND_UNAVAILABLE`: check BetterModel and its last reload. `MISSING_MODEL` or `MISSING_TEXTURES`:
  install the named assets and reload BetterModel. `PACK_UNCONFIGURED`: configure `model_readiness.pack_id`.
  For missing client confirmation, [resend the matching pack](../features/models.md#client-pack).
  A console has no player pack response. `VANILLA` permits the native body without a custom display.

## Population diagnostics

```text
/ma population list
/ma population inspect city_square
/ma population preview city_square
```

Install the [optional square](../configuration/populations.md) first. `list` reports area counts,
target, limit and the last result. `inspect` includes observers, world body and model occupancy,
last evaluation and next attempt in game ticks. `preview` tests the first configured breed and
up to four nearby anchors. It reports the current reason and a corrective action.
The sender's model check is separate: another nearby player can qualify for admission.
The actual weighted choice and live checks can differ.

`doctor`, `profile inspect`, `explain`, `validate` and population diagnostics do not load chunks, spawn animals,
reserve slots, write to the database or publish content. Run population commands on Paper.

## Authoring content

Paths below are relative to `plugins/MAnimals/`. For example, to start a new grazing animal:

```text
/ma new species farm/ox --from ungulate
/ma validate farm/ox
/ma preview farm/ox
/ma reload
```

`new species <id> --from <template>` writes `species/<id>.yml` with an `extends` reference to a loaded template.
It fills missing body settings with a starter mob and movement class. Edit those defaults before deploying.
An existing file or loaded id is never replaced.

`preview [species]` compiles the pending files and shows the body, movement, stages and inherited templates.
`+` means new, `-` means removed, and `=` means the id also exists in the live content. Omit the id for all
species. Like `validate`, this neither writes migrations nor spawns animals or publishes changes.

| Command | Output |
| --- | --- |
| `/ma schema export` | Refreshes `.schema/{species,animations,cosmetics,breed,variant,profiles,populations}.json` from the schemas. Pick the matching JSON Schema in your YAML editor. Run validation for cross-file and dependency checks. |
| `/ma docs export` | Refreshes `docs/dsl.md` with registered mechanics, targeters, goals, events, states, expressions, pet commands, capabilities, needs, stations, personality and emotions, including addon entries. `?` marks optional arguments. |
| `/ma lang extract` | Moves literal display text into `lang/en.yml` and updates references. See [localization](../configuration/localization.md). |

For automatic reloads while editing, see [dev-mode and backups](../configuration/config.md).

## Content packs

```text
/ma pack list
/ma pack info <id>
/ma pack enable <id>
/ma pack disable <id>
```

`manimals.admin.pack` grants these commands. `list` shows the last published packs and any missing
requirements. `info` includes authors and priority. Both switches reload content and persist on success.
See [installing and authoring packs](../configuration/packs.md).

## Spawning

```text
/ma spawn <species> [breed] [gene=value…] [--profile id] [--at world,x,y,z]
```

Use `--profile` once with a loaded [profile ID](../configuration/profiles.md).
Omit it for `legacy`. A missing value, repeated flag, unknown ID or incompatible
species stops the spawn. Region restrictions and spawn vetoes still apply.
The command creates one animal. It does not grant ownership, add a collection
entry or register a population resident.

Without `--at` a player spawns the animal at their feet; the console has no place, so it must give
`--at`. The world must be loaded and `y` must be inside it. Numeric genes take their value in the bounds of the
species; a duration gene is written with its unit, such as `lifespan=30d`. An allele gene is set by breeding, not
here. A value outside the bounds is refused before anything is spawned.

```text
/ma spawn cat
/ma spawn pigeon rock --at world,10,70,10
```

With the [dairy cow files](../features/farm.md#dairy-cow) installed, try
`/ma spawn cow holstein --profile farm` in the pen. From the console, for example,
use `/ma spawn cow holstein yield=1.2 --profile farm --at world,10,70,10`.
With the [optional horse](../configuration/species.md#optional-species) installed, try
`/ma spawn horse arab speed=0.3 --at world,0,64,0`.

## One animal

```text
/ma inspect [entity-uuid] [--source <path>]
```

Without an id, `inspect` shows the animal the player points at, up to 10 blocks away. From the console give the
entity id. The report contains the species, breed, seed, loaded time, genes, character, emotions and the active path
of every behavior region, as well as the variables, the remembered history and the scores of the last `choose`.

`--source genes.speed` also prints the file, line and column the value came from. The layer it came through (template,
species, breed) is not kept in the compiled content yet, so the line names the file only.

## Debugging a behavior

```text
/ma behavior graph [species]
/ma behavior trace <on|off> [entity-uuid]
/ma behavior set <region> <state> [entity-uuid]
/ma behavior emit <event> [key=value…] [entity-uuid]
```

`graph` prints the Mermaid state diagram of the species, by name or of the animal the player points at. `trace` writes
every decision of that animal to the server log. `set` moves a region on the next decision, as the `goto` mechanic
does. `emit` delivers an event to the animal, for example `emit petted` or `emit signal name=danger`.

```text
/ma behavior graph cat
/ma behavior trace on 6f3c2a4e-…
/ma behavior set activity walk 6f3c2a4e-…
/ma behavior emit damaged by=player 6f3c2a4e-…
```

## The debug tag

```text
/ma debug tag [entity-uuid]
```

The tag is a temporary floating text above the animal, refreshed every second with its active region paths, emotions
and the scores of its last choice. Repeat the command to take it away; it is also removed when the plugin stops. The
tag is not saved with the world.

The released plugin targets Paper. A scheduled spawn confirms that a request was queued, not that an animal
was created. Commands that need a live target cannot inspect an entity outside the caller's ownership context.
See [region scheduling](../development/region-scheduling.md) for the current limits.

```text
/ma debug lod
```

Shows how many animals run at each level of detail, and how much of the tick budget the last server tick spent.
The levels follow the distance to the nearest player; see [`simulation`](../configuration/config.md).

## Time

```text
/ma time [multiplier]
```

Without an argument it prints the current scale. `1` is normal speed, `2` makes game time run twice as fast and `0`
stops it. The scale is between 0 and 100 and is not saved across a restart. It changes only the game clock of the
animals, not the ticking of the server.
