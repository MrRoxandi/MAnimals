# Region scheduling and performance checks

**Use Paper.** The distribution does not opt in to Folia. The presence of scheduler APIs on Paper does
not demonstrate that the plugin, BetterModel or any optional bridge works across independently ticking regions.

## What runs where

| Work | Execution context |
| --- | --- |
| Clock and turn selection | Global tick. Region events enqueue membership changes; only the selector mutates the ordered queue. A lagging animal has at most one outstanding simulation turn. |
| Simulation, periodic entity saves and decision results | Body owner. Work for a released binding is discarded. The Folia scheduler follows the entity and drops retired tasks. |
| Behavior evaluation | Async, using the collected world snapshot. Owner targeting resolves a UUID again before reading a player's position. |
| Spawn and block mechanics | Target region. An action that also needs the animal must still own its current binding. |
| Nearby targets | On Folia, enumerate only owned, loaded chunks with resident entities. Check each entity again before reading its bounds. For player distance checks, test ownership before reading world or position. Foreign targets are omitted, so a search near a region boundary can return fewer matches. |
| Animation | Paper samples the loaded models every two ticks. On Folia each animated body schedules its own next sample, stopping when its binding is released or replaced. |
| Nameplates and debug tags | Visibility from a player's context, debug rows from the animal's context, display changes on the display. Regionized expiry allows one refresh interval for queued visibility checks. |
| Startup | Bodies and dropped eggs share one recovery pass. Folia snapshots loaded chunk coordinates, checks residency on the region tick and follows moving entities to their owner. Entity-add listeners cover later loads. |
| Shutdown | After scheduling stops, save each owned body synchronously before detaching its behavior and model. A live disable without ownership logs a warning and retains the last checkpoint. Use a full server stop. |

## Reproducible measurements

Use the same Java 25 installation, machine and power settings for the base and candidate revisions. Run one
command at a time on an idle machine. Record the revision, processor, heap, GC, scores and error bars.

```sh
./gradlew :manimals-architecture-tests:test
./gradlew :manimals-plugin:loadTest --rerun-tasks
./gradlew :manimals-benchmarks:jmh
```

See [Measuring animal workloads](../administration/performance.md) for the cat and city cases, overload,
recovery and soak runs. Farm cases use 200 warmup and 600 measured ticks. Each pen has a nearby player and 100 animals
split equally between chickens, cows, sheep, goats and ducks. It checks full detail and reports simulation
time, mock scheduler time and turns served. Normal tests and `loadTest` both enforce **20 ms mean
simulation time** for 100 animals. Only `loadTest` also checks **40 ms mean mock tick time** for ten
pens; inspect the maximum separately. The normal turn budget
still applies. Farm tests omit rendering, movement effects and real chunk ticking; wall time includes queued
callbacks but does not wait for outstanding async decisions. These numbers are not production MSPT.

`HerdBenchmark.tick` advances 1,000 separate grazer runtimes on one thread in each operation. Its target is
**under 10 ms/op**, without the world or turn budget. Compare the existing single-animal, choice and expression
benchmarks with [the recorded baseline](../../manimals-benchmarks/baseline.json) in their original units.
Keep new measurements separate until repeat runs establish a baseline. Also time built-in content compilation
on the server (target under one second, excluding server startup).

## Before enabling Folia

1. Verify on each target build that normal shutdown grants ownership before the world is saved. Change an
   animal just before stopping, restart with its chunk preloaded and check the last change and a single
   binding. Check that a preloaded egg advances once per interval. Exercise model reload during migration
   and radius searches at a region boundary. Fail the run if the log reports `no shutdown ownership`.
2. Verify the exact BetterModel build, inventory framework, command dispatch, protection and optional bridges
   against Folia. Exercise plugin reload callbacks, remote player permissions and the storage retry path.
   The production descriptor must stay unmarked until that review and an isolated smoke run pass.
3. Use `./gradlew :manimals-plugin:foliaSmokeJar` and copy only
   `manimals-plugin/build/smoke/MAnimals-folia-smoke.jar` into a disposable Folia server with fresh worlds.
   This is the only build that declares `folia-supported: true`. This repository's `runServer` starts
   Paper, not Folia. Start with two distant players; move animals across region boundaries, unload and
   reload chunks, whistle, breed during a pedigree lookup, use stations, toggle tags and sneak. Stop with
   pending work, restart and verify IDs, needs, eggs and models. Check logs for ownership violations, lost
   saves, duplicate animals, stale displays and callbacks after disable.
4. Repeat on Paper with the same content and 1,000 animals. Record `/ma debug lod` alongside server and
   per-region tick statistics. Capture a local spark profile during steady state and during migrations;
   compare hot methods and allocations before changing scheduling or balance. Keep profiles private.
   Verify Paper 1.21.4, 1.21.11 and the target 26.x build separately.
