# Companion collection

Run `/animals starter`, then `/animals pets`. Copy the cat's UUID and use
`/animals activate <id>` on open ground. Try `/animals command <id> follow`.
The bundled cat starts with enough trust for follow, sit, stay and the whistle.
You can claim one starter per player UUID, even if you later give the cat away.

## Commands

Players need `manimals.animals`. The additional `manimals.starter` permission
is also on by default. Disable it if you supply pets only through shops or staff.

| `/animals` arguments | Action |
| --- | --- |
| `pets` | List companion IDs, species and states. `/animals` also lists ordinary owned animals and their last known locations. |
| `activate <id>` | Bring out a dismissed companion or one that has finished recovering. |
| `recall <id>` | Move a loaded companion using the [whistle rules](ownership.md). |
| `dismiss <id>` | Save a loaded companion and free its active slot. Remove passengers and leads first. Player interactions and collection pause during the save. Scheduled products already due still drop. |
| `adopt <id>` | Promote your loaded animal or adopt an eligible stray within six blocks. The animal keeps its ID, appearance and progress. |
| `transfer <id> <player>` | Give a nearby active companion to an online player. Personal access grants are cleared. |
| `grant <player> <species> <key> [profile]` | Staff with `manimals.admin.grant` can grant a dismissed companion. Use a unique key per grant. The default profile is `companion`. |

Example: `/animals grant Alex cat reward-42`. Repeat the same command after
a lost response to check the original grant. Reusing the key for another
buyer, species or profile fails.

## Status and safety

The [ownership limit](ownership.md) counts ordinary animals and companions together.
The [profile](../configuration/profiles.md) separately limits active companions.
The default allows one active companion. Dismiss it before activating another.

* **ACTIVE**: use recall, pet commands, transfer or dismissal.
* **DISMISSED**: activate when ready. With the default profile, quitting or changing
  worlds attempts dismissal. On rejoin, check the list before activating.
* **UNLOADED** or **UNKNOWN**: return to the last location to load the existing
  body. A missing body never authorizes a second spawn.
* **RECOVERING**: wait for the cooldown. Recovery retains the individual and
  its bond. It creates a fresh body, so death drops are not restored as equipment.
* **DECEASED**: permanent death. The record remains visible and the slot is free.
* **PENDING**: wait for the current operation. If this persists after restart,
  back up the database and worlds together. Check the logged UUID, body, owner
  index and `companions` row before intervening. Avoid reissuing a purchase under
  a different key or restoring snapshots while the original body may exist.

The database upgrade adds `companions` alongside `stored_animals`. Existing
saddles retain their tokens. Use one storage mechanism per animal.

If the database cannot open, the server leaves bodies with a non-legacy profile
and saved taming data untouched. Restore database access and restart so the
server can verify their identity and ownership. Legacy animals remain available.

## Shops and population addons

After confirming payment, call `services.companions()?.grant(player, species, "companion", key)`
on the player's thread. Keys are server-wide, 1–128 characters from `a-z`, `0-9`,
`.` `_` `:` `/` `-`. Include the shop and transaction ID. Reserve `starter:` and
`admin:` for the built-in commands. Keep the key across timeouts and restarts.

Never block the server thread. Completions may run inline. Schedule subsequent
world access on the owning thread and recheck the session. `OK` confirms the
grant; `REPLAYED` identifies the same purchase. Fulfill payment only once. For
`BUSY` or a lost response check again with the same key. Hold `UNCERTAIN` for
reconciliation. Handle other failures in the shop, including refunding a
rejected sale. An unavailable service or query cannot confirm ownership.
`getOwned(owner)` stays pending while the collection loads. Only `Ready` can
confirm an empty collection. When checking a quota, `reserved(owner, id)` tells
you whether that specific animal already counts toward `reserved(owner)`.

For a stray, enable `adoption: allow` under its source profile's `policies`
and use `adopt(player, id, "companion")`. Use `managed(id)` to exclude reserved
animals from automatic retirement. A committed profile change can unload the
animal in a listener. Reacquire by ID and query `getOwned(owner)` for status.
`OwnershipChanged` reports a confirmed new owner once. Restores and purchase
replays do not repeat it. `recall` only moves the existing body; inspect the
returned `RecallResult` for the precise reason for refusal.
