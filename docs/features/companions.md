# Companion collection

## First cat

The starter works with the bundled files, a vanilla client and the default
permissions. Run `/ma validate` as staff. As a player:

1. Run `/animals starter`, then `/animals pets`. Copy the dismissed cat's UUID.
2. Stand on clear, solid ground and run `/animals activate <id>`.
3. Use `/animals name <id> Miso` and check `/animals list`.
4. Try `/animals command <id> pet`, then `play`, `follow`, `stay` and `sit`
   one at a time. Wait for the response after each queue confirmation.
   The starter has enough trust for all five orders. Afterwards, you can offer salmon by hand.
5. Run `/animals dismiss <id>`, then `/animals activate <id>` again. Look for
   the same UUID and name. For an unloaded cat, visit the last coordinates
   from `/animals list` to load it first.

Alternatively, open `/animals collection` and left-click the starter egg or
an animal. The active card includes recall, home controls, dismissal, available
orders and appearance. Click the name button and then the suggestion in chat
to enter a name. Use the clock to refresh orders after a response. Sneak-click
your pet with an empty hand to open its regular card. Existing custom card
layouts can add a free button with `action: collection` and `title: "@collection.title"`.
With the GUI disabled, `/animals collection` shows the text list.
The menu and order replies follow the player's client language (English or
Russian, with English fallback). Server translations in `lang/en.yml` and
`lang/ru.yml` replace the entire [language file](../configuration/localization.md).
After an upgrade, run `/ma validate --profile companion` to find missing messages.

The bundled cat starts with enough trust for petting, play, follow, sit, stay,
home and the whistle. Advanced [RP gestures](roleplay.md) are optional.
You can claim one starter per player UUID, even if you later give the cat away.

On an [RP server](roleplay.md#character-ownership), select your character before
claiming a companion. Both `/animals` and `/animals pets` hide other characters'
animals. Dismiss an active pet before switching if you need its slot. Switching
characters leaves the pet in place and keeps its owner, home and history.

## Commands

Players need `manimals.animals`. The additional `manimals.starter` permission
is also on by default. Disable it if you supply pets only through shops or staff.

| `/animals` arguments | Action |
| --- | --- |
| `pets` | List companion IDs, species and states. `/animals` also lists ordinary owned animals and their last known locations. |
| `collection` | Browse your current character's companions, 27 per page. Reopen after switching characters. |
| `activate <id>` | Bring out a dismissed companion or one that has finished recovering. |
| `recall <id>` | Move a loaded companion using the [whistle rules](ownership.md). |
| `sethome <id>` | Assign or replace this pet's home at the block under your feet. Stand on safe ground. |
| `unsethome <id>` | Clear the assignment, even after the destination disappears. |
| `command <id> home` | Ask your pet to walk home. |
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
* **AT_HOME**: active and currently standing in its verified home block. It still occupies a slot.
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

Disabling pet commands, taming or ownership keeps the configured death policy.
The recovery timer continues while gameplay is disabled. If the species or
companion profile is missing at death, the entry stays **PENDING** with its
owner and slot reserved for investigation. The server logs the affected ID.

The database upgrade adds `companions` alongside `stored_animals`. Existing
saddles retain their tokens. Use one storage mechanism per animal.

If the database cannot open, the server leaves bodies with a non-legacy profile
and saved taming data untouched. Restore database access and restart so the
server can verify their identity and ownership. Legacy animals remain available.

## Home and travel

Only the current owner can set, clear or use a personal home. The animal must be
loaded in the same world. Assignment checks safe space for the whole animal.
The destination must remain loaded, supported and permitted by region rules.
If a floor disappears, repair it or set another home. Reissue the command after
an unload or profile change. Normal dismissal keeps the assignment. Transferring
the pet clears it, including when you later get the pet back.

Recall is manual by default. To recall active companions after a same-world
player teleport, set `whistle: {on_travel: true}` in `modules/ownership.yaml`.
The check runs one tick later and requires the same player session, destination
and loaded companion. It uses the ordinary range, cooldown, trust, region,
safe landing and `AnimalRecallEvent` checks. It never loads chunks or creates a body.
World changes still follow the profile's `departure` setting.

Shelter and housing addons can use `services.homes()` on the local player and
animal thread. `set(id, player, region)` can require a named protection region;
pass `null` for ordinary safe ground. `clear(id, player)` removes it.
`destination(id, actorUUID)` returns a current `HomeAnchor` or `null`. Resolve
again before use. The assignment ID changes even on reassignment to the same block.

## Appearance

The starter cat comes with its original tabby or red coat. An addon must
unlock `calico` or `black` before you can select it in `/animals collection`.
For a timed trial, the addon calls `grantUntil` as shown below. Opening the
menu does not start a trial. Use `/animals skin <id>` to list unlocks,
`/animals skin <id> calico` or `black` to select one and `none` to restore
the original coat.

With the default interaction settings, right-click your cat with a lead in
the main hand.
If RP interactions are active for the profile, use its leash gesture instead.
When your cat is leashed to you, right-click it with an empty main hand to
remove the lead. Do this before recall or dismissal.

The optional [collar](../examples/optional/cosmetics/cat_collar.yml),
[winter coat](../examples/optional/cosmetics/cat_coat.yml) and
[tag](../examples/optional/cosmetics/cat_tag.yml) are recipes for a custom
[cat model](models.md). Prepare hidden bones `part#collar/red`, `part#coat/winter`
and `part#tag/brass` on that model and its variants. Configure it for the cat,
keep the matching `cosmetic_slots`, then copy the desired recipes into
`plugins/MAnimals/cosmetics/`. Check for conflicts with existing item mappings.
Validate, reload and send the pack. With red dye, a leather chestplate or a
name tag in hand, use `/animals equip <id>`. Missing parts prevent fitting.
Vanilla cats have no clothing bones. See [cosmetics](cosmetics.md) for removal.

On the animal thread, an addon can unlock a permanent coat with
`services.skins()?.grant(cat, "calico")` or a timed coat with
`services.skins()?.grantUntil(cat, "black", services.gameTick() + 12000L)`.
Check for `true` before confirming delivery. Store the original absolute game
tick deadline for retries. Earlier deadlines never shorten a grant. Individual
grants follow the animal across transfers. An expired temporary coat disappears
from the choices immediately. The next scheduled turn of a loaded animal
clears the coat even when simulation is disabled or paused. A dismissed
animal loses the expired coat when restored.
Granting the same coat permanently to the animal replaces its timer.

## Shops and population addons

Example: a token shop confirms and reserves one cat voucher for Alex under receipt
`shop:square:42`. Persist the receipt, buyer and selected character before
dispatch. On Alex's thread call
`services.companions()?.grant(alex, "manimals:cat", "companion", "shop:square:42")`.
On `OK` or `REPLAYED`, record the returned animal UUID and finalize the voucher
once. If the shop crashes after the grant, retry the same receipt for the
same buyer and character. A confirmed refusal such as `COLLECTION_LIMIT`
releases the reservation or refunds an already debited voucher once. A key
conflict needs staff review. If the result is uncertain, keep the reservation
and reconcile before refunding. Rolling back a shop transaction cannot undo
a committed animal grant.

Keys are server-wide, 1-128 characters from `a-z`, `0-9`,
`.` `_` `:` `/` `-`. Include the shop and transaction ID. Reserve `starter:` and
`admin:` for the built-in commands. Keep the key across timeouts and restarts.

Never block the server thread. Completions may run inline. Schedule subsequent
world access on the owning thread and recheck the session. `OK` confirms the
grant; `REPLAYED` identifies the same purchase. Fulfill payment only once. For
`BUSY` or a lost response check again with the same key. Hold `UNCERTAIN` for
reconciliation. Handle other failures in the shop, including refunding a
rejected sale. An unavailable service or query cannot confirm ownership.
`getOwned(owner)` is an account-wide provider read, including other characters.
For player displays use [an actor session](../api/README.md#character-integration).
Both reads stay pending while the collection loads. Only `Ready` can
confirm an empty collection. When checking a quota, `reserved(owner, id)` tells
you whether that specific animal already counts toward `reserved(owner)`.

For a stray, enable `adoption: allow` under its source profile's `policies`
and use `adopt(player, id, "companion")`. Use `managed(id)` to exclude reserved
animals from automatic retirement. A committed profile change can unload the
animal in a listener. Reacquire by ID and query `getOwned(owner)` for status.
`OwnershipChanged` reports a confirmed new owner once. Restores and purchase
replays do not repeat it. `recall` only moves the existing body; inspect the
returned `RecallResult` for the precise reason for refusal.
