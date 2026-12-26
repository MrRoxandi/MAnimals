# Owners, access and limits

Taming gives an animal an owner (see [taming](taming.md)). The owner can do everything with it. Other players need a
right: `feed`, `ride`, `milk`, `breed`, `slaughter` or `manage`. Right-clicking an animal that is not yours is
cancelled unless you have the right (`milk` for a bucket or a bottle, `feed` otherwise). Players with
`manimals.ownership.bypass` are not stopped.

With MarriageMaster installed, the owner's current spouses may feed, milk and ride without a personal grant.
Breeding, slaughter and management still need explicit permission. Divorce removes group access on the next
check. If MarriageMaster is unavailable, only personal grants and ownership apply.

To disable this integration, set `enabled: false` in `modules/bridge-marriagemaster.yaml` and restart the server.
Addons can supply other groups through `Ownership.addGroups`.

## Commands

For a [companion](companions.md), use `/animals pets` for its UUID and status.
Use `dismiss` to put it away and `transfer` to give it to another player.
Companions cannot be released into the wild or put into storage saddles.

| Command | What it does |
|---------|--------------|
| `/animals` | Lists your animals with number, name and last known place. |
| `/animals name <animal> <name>` | Names an animal that is loaded near you. |
| `/animals access <animal> [list]` | Shows who else may use it. |
| `/animals access <animal> add <player> [rights]` | Grants rights; `feed` without a list. |
| `/animals access <animal> remove <player>` | Takes the access away. |
| `/animals release <animal>` | The animal becomes wild; owner, access and name go, genes and journal stay. |
| `/animals whistle <animal>` | Calls a loaded animal to a safe spot beside you in the same world. |

An animal is picked by its number in the list or by its name. `/animals` needs `manimals.animals` (everyone by default).

## Limits and the index

```yaml
limits:
  default: 10        # animals per player without a manimals.limit.<n> permission
  per_chunk: 0       # animals in one chunk; 0 is no limit
  name_length: 32
owners_index:
  flush: 5           # minutes between writes of the last position
whistle:
  trust: 80
  range: 128           # maximum distance in blocks, including height
  cooldown_ticks: 200  # per animal after success; 0 disables the cooldown
```

A player owns as many animals as the largest `manimals.limit.<n>` permission they have, or `limits.default`. Taming
and births are refused when the limit of the player or of the chunk is reached. The database table `owners_index`
holds the owner, species, name and last position of every owned animal for `/animals`.

The list loads in the background on join or first lookup. `/animals` distinguishes a list that is still loading,
an unavailable index and a successfully loaded empty list. Retry after a loading or availability message.
Purchases, transfers and taming require a known count, including for offline buyers. If a database write fails,
check the server log for the animal ID. The writer saves the latest pending change per animal in
`owner-index-pending/` in the plugin data folder. The next index read retries and verifies these changes,
including after a restart. Keep this folder with the database when backing up the server.
If a record is damaged, incomplete or belongs to a different database, the index stays unavailable.
Stop the server and check the database configuration and recovery files against your backup before restarting.
Deleting pending files can lose ownership changes. When a body loads, its live owner and name refresh the index.
Unloading a chunk or failing to find a body keeps the record.

### Reading the list from an addon

Use `ownership.ownedState(playerId)` for an immediate result, or `ownership.getOwned(playerId)` for a
`CompletionStage<OwnerRead>` that waits for the pending query. Never block the game thread on the stage.
Only `OwnerRead.Ready` has a `list`. The other states are `Loading` and `Unavailable`.
The older `owned(playerId)` returns an empty list in both cases.

Each record has an `entry`, a `status` and a process-local `revision`. `ACTIVE` means the body was bound,
`UNLOADED` means it detached and `STORED` means storage was confirmed. A row without a confirmed observation
is `UNKNOWN`, including after a restart. Confirmed death (`DECEASED`) removes the row from the collection.
Callbacks may run on a worker. Schedule actions on the owning thread, compare the current revision and check
the live animal ID, owner and access again before changing anything.

## Manual recall

Put `whistle` in `modules/ownership.yaml` to override the defaults. Travel never recalls animals automatically.
If the body is unloaded, move closer to its last known position and try again. A whistle never loads chunks,
creates a replacement animal or removes an entry from the list. The cooldown resets on restart.

Both you and the animal must be alive, out of vehicles and in the same world. Dismount any passengers
and remove the lead first. The server checks [region flags](worldguard.md), the world border and four
positions beside you at your feet's block height. Leave clear air over a solid, opaque floor across the
animal's footprint. Aquatic species need water throughout that space. Both `manimals-recall`
and `manimals-pet-enter` must allow every block the animal will occupy, including head height.

Add-ons can call `Ownership.recall(animalId, player, done)` on the player's thread. The caller needs
`manimals.animals`, management rights and enough trust. The built-in service requires local access to
both entities and the landing. It fires a cancellable `AnimalRecallEvent` with the owner and caller UUIDs
and proposed coordinates, then rechecks the live bond, access, positions and landing. The callback
receives a final `RecallResult` on the same thread and can run immediately. Only `RECALLED` means
success. The built-in `Ownership.summon` schedules both the recall and its boolean callback
on the player's thread.
