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

| Command | What it does |
|---------|--------------|
| `/animals` | Lists your animals with number, name and last known place. |
| `/animals name <animal> <name>` | Names an animal that is loaded near you. |
| `/animals access <animal> [list]` | Shows who else may use it. |
| `/animals access <animal> add <player> [rights]` | Grants rights; `feed` without a list. |
| `/animals access <animal> remove <player>` | Takes the access away. |
| `/animals release <animal>` | The animal becomes wild; owner, access and name go, genes and journal stay. |
| `/animals whistle <animal>` | Calls the animal to you, even from an unloaded chunk, if its trust is at least `whistle.trust`. |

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
```

A player owns as many animals as the largest `manimals.limit.<n>` permission they have, or `limits.default`. Taming
and births are refused when the limit of the player or of the chunk is reached. The database table `owners_index`
holds the owner, species, name and last position of every owned animal; the whistle and `/animals` use it.
