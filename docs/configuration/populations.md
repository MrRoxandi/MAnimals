# Ambient populations

On Paper, one `populations/<area>.yml` file creates a shared population for a
named area. Its anchors are exact standing points. Two people approaching
the same square share the same target and limits. With no files installed,
automatic admission and vanilla conversion are off.
On servers with independent region schedulers the coordinator stays disabled
and admission returns `UNAVAILABLE`.

## Try a square

1. Copy the [ambient profile](../examples/optional/profiles/ambient.yml) into
   `plugins/MAnimals/profiles/` and the [square](../examples/optional/populations/city_square.yml)
   into `plugins/MAnimals/populations/`. Keep existing custom files backed up.
2. Set `habitat.world` to the exact world name. Replace every anchor with the
   coordinates of an air block just above a solid floor. Specify the floor
   materials under `surfaces`. Leave space around each landing.
3. For the bundled pigeon prepare the [models and client pack](../features/models.md)
   and set `model_readiness.pack_id`. A vanilla species can run without BetterModel.
4. Run `/ma validate`, then `/ma reload`. Visit in clear daylight, between
   12 and 48 blocks from the points. The destination chunks must already be loaded.

## Area settings

`species` names one species. `breeds` optionally maps its breed IDs to positive
integer weights. The sample chooses `rock` and `fantail` with weights 8 and 2.
Omit the map for the species default. Natural variant selection still applies.
`profile` references a compiled, compatible ephemeral profile. Use the minimal
profile above. Only behavior, animation, simulation, personality and herd are
eligible. Use `visual-forage` to leave crops, supplies and dropped food intact.

`habitat.anchors` maps up to 64 names to integer `x`, `y`, `z` coordinates and
an optional positive `weight` (default 1). The destination is centered on x
and z. `conditions` optionally filters by `day` (world time 0–11999), `night`,
`rain` (storm, including thunder), or `'!rain'`. `biomes` optionally lists
qualified biome keys such as `minecraft:plains`. Keep at least one valid anchor
for every animal you want on the ground.

| `population` key | Square | Meaning |
| --- | ---: | --- |
| `target-per-area` | 12 | Stop admitting at this occupancy. |
| `max-per-area` | 18 | Absolute area ceiling; must cover the target. |
| `max-per-world` | 80 | Combined body limit across areas in this world, up to 4096. |
| `max-models-per-world` | 80 | Combined model slots. Defaults to the body limit; zero disables modeled admissions. |
| `group-size` | `3..6` | Draw the group size once, up to 16. Fill it gradually, stopping at any cap. |
| `minimum-distance` | 12 | No appearance within this many blocks of any player. Optional; default 12. |
| `activation-radius` | 48 | Require an online, living, non-spectating viewer within this distance. |
| `deactivation-radius` | 80 | Must exceed activation and be at most 256. Check distance from the actual body. |
| `respawn-delay` | `45s` | Game-clock delay between groups, after a refused spawn and after a slot is freed. |

Use the same world limits in every file for the world. The model limit counts
carriers and potentially modeled vanilla animals even during native fallback.
Lowering a limit stops further admissions. The coordinator leaves existing
bodies alone. Returning residents and new admissions share one turn per server
tick. Returning residents take priority, including during startup and when
missing content becomes available again. Their bodies stay in the world while
they wait. `metrics().pending` includes these wakeups. A full simulation budget,
queued simulation work or overdue turns pause both wakeups and admissions.
New admissions rotate through the areas, probing up to four candidates per
turn. Only one request per area can wait for that turn. These are work limits;
the time spent by a provider or listener can vary.

Checks include `manimals-wild-spawn`, profile spawn, entry and visibility
restrictions, world border, loaded footprint, clear air, floor and nearby
living entities. Native bodies use a conservative three-block clearance.
Carriers require their configured footprint, available assets and a nearby
viewer with confirmed pack status within both `activation-radius` and
`simulation.lod.simple_radius`. The minimum distance limits sudden appearances;
it does not guarantee that the spawn point is out of sight.

## Optional conversion

For a **vanilla** body only, add a top-level `convert: [NATURAL]`, `[SPAWNER]`
or both. Each world, entity type and reason must identify exactly one area.
The native spawn must be on an anchor to enter the queue. The coordinator
checks the location and cancellation again in its turn. It binds the original body in place with
its native UUID and spawn reason. Custom spawns, existing individuals, marked,
named, ridden, leashed, equipped or tamed bodies are excluded. A refused
conversion leaves the vanilla body with its provider.

## Lifecycle and diagnosis

Run `/ma population list`, `/ma population inspect city_square` and
`/ma population preview city_square` with `manimals.admin.population`.
See [population diagnostics](../administration/commands.md#population-diagnostics)
for the difference between the last decision and a read-only preview.

Only admitted individuals occupy slots. The world stores each slot under
`manimals:population/<animal UUID>` with its body UUID, area, anchor, model
reservation, source, group and species. Model reservations follow the resident
species across area changes. Older slots reserve a model until their body
returns and supplies the species. Back up the entire world including its data and
entities together. Unload and freeze keep the reservation. A confirmed
death, retirement or explicit promotion to a persistent profile releases it.
Missing or mismatched bodies stay reserved to prevent duplicate creation.
Restore matching world data if slots and bodies disagree. Removing a
definition stops management; restore it to resume.

The server checks one retirement candidate at a time. It checks tracking and
distance again after the asynchronous ownership and journal checks. Recent
damage or interaction, ownership, a name, leash, cargo, riders, stored module
data or uncertain storage protect the animal. After three refusals, a new
viewer visit is required before another automatic attempt. Retirement
produces neither loot nor a death record.

Addons can call `api.populations()` after enable. `list()`, `inspect(area)`,
`anchor(id)`, `flock(id)`, `metrics()` and `preview(area)` are Paper server-thread reads.
`flock` returns the active IDs in the individual's admission group, including
itself. It needs no herd module. Recheck the bodies and their locations for
movement or proximity decisions.
`inspect` counts nearby observers once per player, and reports world body and
model occupancy including reservations. `preview` checks the first configured
breed and up to four nearby anchors without spawning, rolling or reserving.
Different weighted choices can produce a different admission result.
`UNLOADED` means a footprint crosses an unloaded chunk. `UNSAFE` means to
check the floor, border, clearance and occupants. Check model installation for
`BACKEND_UNAVAILABLE` or `MISSING_MODEL`, and the player's pack response for
`VIEWER_UNCONFIRMED`. `OVER_BUDGET` can mean a duplicate queued request or
simulation pressure. `spawnPopulation(area)` accepts requests from any thread
and returns a `CompletionStage<PopulationResult>`. Only `SPAWNED` includes a
confirmed animal ID. Never wait on the server thread. Reschedule world access
and look up the current animal after completion.
