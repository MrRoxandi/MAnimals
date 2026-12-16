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
| Stations, crops and nearby targets | Search from the animal's context and skip foreign candidates. Loaded chunks alone do not establish ownership. |
| Nameplates and debug tags | Visibility from a player's context, debug rows from the animal's context, display changes on the display. Regionized expiry allows one refresh interval for queued visibility checks. |
| Startup | Paper recovers loaded bodies and eggs. The regionized path relies on entity-add events; there is no global world scan. |

## Reproducible measurements

Use the same Java 25 installation, machine and power settings for the base and candidate revisions. Run one
command at a time on an idle machine. Record the revision, processor, heap, GC, scores and error bars.

```sh
./gradlew :manimals-architecture-tests:test
./gradlew :manimals-plugin:loadTest --rerun-tasks
./gradlew :manimals-benchmarks:jmh
```

The load task runs 200 warmup and 600 measured ticks per case. Each pen has a nearby player and 100 animals
split equally between chickens, cows, sheep, goats and ducks. It checks full detail and reports simulation
time, mock scheduler time and turns served. The 100-animal regression limit is **20 ms mean simulation time**.
The ten-pen limit is **40 ms mean mock tick time**; inspect the maximum separately. The normal turn budget
still applies. MockBukkit omits rendering, movement effects and real chunk ticking; wall time includes queued
callbacks but does not wait for outstanding async decisions. These numbers are not production MSPT.

`HerdBenchmark.tick` advances 1,000 separate grazer runtimes on one thread in each operation. Its target is
**under 10 ms/op**, without the world or turn budget. Compare the existing single-animal, choice and expression
benchmarks with [the recorded baseline](../../manimals-benchmarks/baseline.json) in their original units.
Keep new measurements separate until repeat runs establish a baseline. Also time built-in content compilation
on the server (target under one second, excluding server startup).

## Before enabling Folia

1. Resolve lifecycle ownership: check chunks already loaded before listener registration, and arrange a final
   entity-owned save and model teardown before shutdown stops accepting tasks. `AnimalBinder.releaseAll`
   still assumes exclusive access. Review global animation traversal, reload fan-out, region migration,
   and radius queries that may span foreign chunks even when returned entities are filtered.
2. Verify the exact BetterModel build, inventory framework, command dispatch, protection and optional bridges
   against Folia. Exercise plugin reload callbacks, remote player permissions and the storage retry path.
   The production descriptor must stay unmarked until that review and an isolated smoke run pass.
3. Use a disposable test build and fresh worlds for a Folia smoke run. This repository's `runServer` starts
   Paper, not Folia. Start with two distant players; move animals across region boundaries, unload and
   reload chunks, whistle, breed during a pedigree lookup, use stations, toggle tags and sneak. Stop with
   pending work, restart and verify IDs, needs, eggs and models. Check logs for ownership violations, lost
   saves, duplicate animals, stale displays and callbacks after disable.
4. Repeat on Paper with the same content and 1,000 animals. Record `/ma debug lod` alongside server and
   per-region tick statistics. Capture a local spark profile during steady state and during migrations;
   compare hot methods and allocations before changing scheduling or balance. Keep profiles private.
   Verify Paper 1.21.4, 1.21.11 and the target 26.x build separately.
