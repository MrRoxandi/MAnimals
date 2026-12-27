# Measuring animal workloads

Run from a checkout with Java 25. Save the console lines starting with `LOAD` and the revision.
The task runs fresh JVMs for the cat, city and farm suites. It requires no game server, model pack
or client. It runs separately from coverage verification.

```sh
./gradlew :manimals-plugin:loadTest --max-workers=2
./gradlew :manimals-plugin:loadTest --tests '*CityLoadTest' -PsoakMinutes=30 --max-workers=2
```

By default the dense square runs once. Set `soakMinutes` to an integer from 30 through 60 to
repeat 600-tick square windows in the same runtime for at least that many **wall-clock minutes**.
The clock starts after the city setup, overload and wake checks. Each window checks active bodies,
model slots, mock trackers, navigation limits and progress. Compare heap, GC, task counts, queues
and tail times across windows. The final unload must release the trackers and drain navigation.

## What runs

- **Cats:** one observer, first alone and then with a single native cat before enabling MAnimals.
  The managed cases grow from one tame companion to 50, 150 and 300 full-detail cats including
  that companion. After each window, 20 alternating `sit` and `stay` requests must reach the
  matching command completion event with `EXECUTED` status. This measures behavior response;
  it does not wait for the requested pose to appear.
- **City:** 20 observers rotate through 10 districts 256 blocks apart, two per district, changing
  location 100 times. The 1,000 logical records comprise 900 distinct SQLite owner-index entries
  without bodies and 100 admitted pigeons. The owner rows are read back and receive 30 position
  updates. They do not occupy population slots or represent 900 queued spawns. Each area requests
  100 birds; the **shared** world and model caps are both 100. The real population director
  handles placement, one deliberate veto, group sizes 3–6, radii 48/80 and a two-tick respawn delay.
  The first admission window includes cold placement after initialization and index seeding.
- **Pressure and recovery:** one resident is forgotten and removed; another is unloaded and queued
  to return. For 120 ticks, `simple_every: 1t`, `max_animals: 1` and `max_skip: 2` force overdue
  work while new admissions and the waiting wake are held. Restoring defaults must wake the
  resident and allow one replacement. A second unload/rebind of all 100 residents checks stable
  IDs and at most one materialization per tick. Unload here means releasing the binding; mock
  entities remain in the world. Dormant residents keep their capacity.
- **Dense square:** all 100 birds start in a 10×10 grid. Twenty observers circle them each tick.
  The test periodically regroups the birds. Both city cases use a test behavior cycling between
  flock signals, wandering and stopping. Real carrier routing and clearance checks produce
  impulses; the fixture applies them by teleport. There is no native physics. Pack responses
  are simulated and a synthetic bird tracker stands in for each pigeon model.
- **Farm:** 100 and 1,000 full-detail animals in pens of 100, split equally between chickens,
  cows, sheep, goats and ducks. Both `:manimals-plugin:test` and `:manimals-plugin:loadTest`
  enforce the 20 ms mean simulation limit for one pen. Only `loadTest` grows the farm to
  ten pens and checks the 40 ms mean scheduler limit. Cats and farm animals use
  real behavior decisions with movement and audiovisual effects stubbed.

## Reading the output

The baselines, managed cat cases and farm cases each use 200 warmup ticks and 600 measured ticks.
City admission, recovery and wake each take 200 measured ticks; city movement and each square
take 600. The final queue drain takes 100. The city cases run consecutively without extra warmup.
The normal simulation limits are 64 animals, 4 ms and 40 skipped turns. A forced turn can exceed
the budget. The shared navigation limits are 64 steering steps, eight searches and 16 flock scans
per tick. Model refresh visits rotate every two ticks, up to the animal count budget per pass.

- `mockNs` is nearest-rank p50/p95/p99 in nanoseconds for one MockBukkit scheduler tick.
  It includes synchronous callbacks, excludes fixture movement and bookkeeping, and does not
  wait for async work. `meanDeltaMs` compares window means against the indicated empty or native
  baseline. Ticks run as fast as possible. These are **not Paper MSPT or TPS**.
- `nsPerTick:calls` gives p50/p95/p99 of **inclusive elapsed nanoseconds accumulated per tick**
  and the total call count. Zero-work ticks count. `TICK` covers the core callback, `SIMULATION`
  the turn selector and inline work, `PERCEPTION` event collection, `DECISION` async evaluation,
  `APPLY` intent application and `MOVEMENT` guarded route dispatch. `ANIMATION` includes `MODEL`
  visits, even for native bodies without a tracker. `PROVIDER` samples season lookup including
  provider absence. `SAVE` covers periodic binding and clock checkpoints. `POPULATION` covers
  the director callback. `DB_WAIT` and `DB_WORK` measure queue delay and writer execution.
  Work is charged on completion; concurrent samples can cross tick and window boundaries.
  Nested and concurrent phases cannot be added to reconstruct a tick.
- `overMs` counts simulation samples reaching the configured time limit, `overCount` counts
  ticks serving more than the count limit and `degraded` includes exhaustion or overdue work.
  `backlogMax` counts due turns left waiting. Population, navigation, scheduled task and DB queue
  maxima are post-tick samples. `deferred` combines steering and search denials; searches per
  game second assume 20 ticks. `pendingMax` sums waiting and reserved turns for steering and
  search. Each budget accepts up to 4,096 waiting IDs; one animal can have both kinds of ticket.
  Flock work has separate counters.
- Heap delta is used heap at the end minus the start, including test allocations. It can be
  negative. GC reports JVM collection count and cumulative collection time in milliseconds.
  Mock event history is cleared every 20 ticks. This is not a retained-heap or allocation profile.
  Model slots include dormant reservations; `trackers` counts bodies with a live fake tracker.
  `displays` counts mock display entities. No first visible frame is measured.

## One observed mock run

Windows 11 Pro, Ryzen 7 3700X (8 cores, 16 logical processors), 512 MiB maximum test heap,
Java `25.0.5.1+2-LTS`, Gradle 9.9.3, Kotlin 2.4.21, MockBukkit 4.116.3, SQLite JDBC 3.45.3.0.
The build targets Paper API `1.21.11-R0.1-SNAPSHOT` and BetterModel API `3.8.0`. Neither server
nor renderer ran. Cat and city runtimes use seed 17; UUIDs, worker scheduling and the farm seed
vary. This was one default run without coverage instrumentation or the extended soak.

| Case | Mock ms p50 / p95 / p99 | Mean ms | Degraded ticks | Peak turn backlog | Heap Δ MiB | GC count / ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| One observer, empty | 0.0015 / 0.0080 / 0.0287 | 0.0029 | — | — | +1 | 0 / 0 |
| One native cat | 0.0007 / 0.0014 / 0.0072 | 0.0012 | — | — | +1 | 0 / 0 |
| One companion | 0.102 / 0.410 / 0.713 | 0.164 | 1 | 0 | +6 | 0 / 0 |
| 50 cats | 1.351 / 2.335 / 4.188 | 1.464 | 0 | 0 | −16.4 | 10 / 25 |
| 150 cats | 5.666 / 7.741 / 9.026 | 5.785 | 600 | 147 | +67.7 | 31 / 81 |
| 300 cats | 10.029 / 13.711 / 15.884 | 10.318 | 600 | 294 | +29.2 | 31 / 68 |
| 20 observers, empty | 0.0023 / 0.0057 / 0.0356 | 0.0038 | — | — | +2 | 0 / 0 |
| Cold admission | 4.292 / 9.222 / 20.713 | 4.925 | 1 | 0 | −32.8 | 3 / 12 |
| City | 2.365 / 4.887 / 8.811 | 2.696 | 68 | 36 | +127.9 | 26 / 108 |
| Overload | 1.705 / 13.833 / 26.374 | 5.710 | 120 | 97 | +42.6 | 5 / 25 |
| Recovery | 1.274 / 4.471 / 6.122 | 1.774 | 4 | 78 | −40.5 | 2 / 11 |
| Wake | 3.095 / 5.861 / 7.305 | 3.317 | 0 | 0 | +46.3 | 3 / 5 |
| Square | 2.457 / 3.799 / 6.955 | 2.567 | 11 | 8 | +28.4 | 11 / 38 |
| Farm 100 | 3.722 / 5.493 / 6.854 | 3.804 | 600 | 99 | +8.3 | 32 / 67 |
| Farm 1,000 | 10.269 / 22.683 / 320.222 | 19.045 | 600 | 992 | +61.3 | 30 / 159 |

The city added 2.692 ms to the mean against the 20-observer baseline. Its 30 SQLite tasks
waited 0.0835 ms on average. Here are selected phase samples from those same 600 city ticks:

| Phase | Inclusive ms per tick p50 / p95 / p99 | Calls |
| --- | ---: | ---: |
| Core tick | 2.036 / 4.408 / 8.523 | 600 |
| Simulation | 1.107 / 2.742 / 7.048 | 600 |
| Perception | 0.808 / 1.981 / 6.288 | 2,963 |
| Async decision | 0.217 / 0.471 / 1.558 | 2,963 |
| Apply | 0.129 / 0.262 / 0.414 | 2,966 |
| Movement | 0.579 / 0.928 / 1.262 | 38,223 |
| Animation | 0 / 0.324 / 0.489 | 300 |
| Model visits | 0 / 0.265 / 0.396 | 15,000 |
| Season lookup | 0.003 / 0.010 / 0.015 | 36,753 |
| Population | 0.058 / 0.132 / 0.272 | 600 |
| DB work | 0 / 0 / 12.218 | 30 |

The square recorded 3,401 search attempts (113.4 per simulated second),
743 flock scans and 4,116 movement/search deferrals. Peak navigation backlog was 71; three
turns were pending at the end and zero after the unload and drain.

Of 101 initial spawn requests, one was vetoed. The first successful spawn had a fake tracker
by tick two. During overload, 40 ticks exceeded the one-animal selection limit, one wake
waited and no new admissions occurred. Recovery restored 100 active residents and 100 trackers.
Unloading all residents left 100 occupied body and model slots, zero active residents and zero
trackers. Wake p50/p95/p99 was 50/95/99 ticks. At 300 cats, command completion took 7/10/11 ticks.

**The farm mean hides large spikes.** With 1,000 animals, 590 of 600 ticks reached the
simulation time limit and 15 exceeded the count limit. The slowest mock tick took 458 ms.
Start with smaller caps and check tail latency, backlog and real client behavior before scaling.

## Separate 30-minute square soak

On the same setup, 113 consecutive windows covered 67,800 mock ticks. All 113 ended with
100 active residents, 100 occupied slots, 100 model slots and 100 fake trackers. No new
admissions or retirements occurred in those windows. The population queue stayed empty at
sampling points. Peak pending navigation turns reached 79 and dropped to zero after the final
release and drain. There were 384,980 searches, 84,679 flock scans, 263 degraded ticks and
38 ticks at or above the simulation time budget.

| 600-tick window | Mock tick ms p50 / p95 / p99 | Core callback ms p50 / p95 / p99 | GC count / ms |
| --- | ---: | ---: | ---: |
| First | 1.489 / 2.462 / 4.781 | 1.067 / 1.725 / 3.604 | 11 / 33 |
| Last | 19.348 / 28.758 / 156.890 | 0.991 / 1.997 / 2.456 | 263 / 6,552 |

**Mock scheduler overhead grows with run length.** MockBukkit 4.116.3 retains cancelled
one-shot tasks in its task map. Both tick processing and the pending-task query copy that
history, even though the observed count of pending tasks peaked at 17. The last window had
much higher GC time and mock tick latency. The core callback measures only part of the work.
Use a live profiler to investigate memory retention and server latency. The 60-minute option
has not been verified and may put additional pressure on the test heap.

## Live acceptance still required

On separate disposable copies, record the exact Paper build for 1.21.4, 1.21.11 and the target
26.x release, Java build, compatible BetterModel build, client, pack ID and hash, world, settings,
hardware and GC. Start with a backup and test restoration before upgrading existing data.
Repeat the empty, native, growing and city cases with the same observation period and player
routes. Compare server MSPT distributions and deltas, native goals, DB lag, loaded chunks,
display/tracker counts, GC and client frame times. Time the first visible frame from approach
and wake. Check two approaches to one square, unload, rejoin, restart, declined or missing packs
and concurrent reload. Watch for duplicates, missing bodies, unexpected chunk loads, abrupt
despawns and ownership loss. Verify a 30–60 minute live soak and inspect the slowest ticks before
increasing caps. Mock results do not establish client compatibility, Folia support or a 4 ms guarantee.
