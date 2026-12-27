# Fit a brass leg band

Give one player a quiet rock pigeon, put a band on its left leg and recover the
item. The optional second exercise uses two precise right-clicks. Use a test
server: a grant creates a persistent companion.

## 1. Install the three files

Start Paper once with MAnimals and BetterModel 3.8.0 or newer. Follow the
[model and pack setup](README.md#send-the-client-pack) with the stock
[pigeon models](README.md#6-read-the-finished-pigeon-rig). This exercise uses
[pigeon_rock.bbmodel](pigeon_rock.bbmodel).
After `/bettermodel reload`, distribute the rebuilt pack with a fresh UUID,
set `model_readiness.pack_id` in `plugins/MAnimals/config.yml` to that UUID,
run `/ma reload` and send the pack to the player. The owner needs a successful
load response. Accepting the download alone leaves activation blocked.

Copy these files from [pigeon-workshop](../examples/pigeon-workshop/) into
`plugins/MAnimals/`, keeping the folders shown:

| File | What it does |
| --- | --- |
| [species/workshop_pigeon.yml](../examples/pigeon-workshop/species/workshop_pigeon.yml) | Reuses the rock model and `birds/pigeon` animations. A single idle state keeps the bird still for fitting. |
| [profiles/workshop.yml](../examples/pigeon-workshop/profiles/workshop.yml) | Enables persistent ownership and cosmetics for this species. |
| [cosmetics/brass_band.yml](../examples/pigeon-workshop/cosmetics/brass_band.yml) | Maps one gold nugget to the `band` slot on this species only. |

Leave `modules/` for step 3. On an existing server, check for another cosmetic
using `minecraft:gold_nugget`. Leave the stock `pigeon`, `dove` behavior and
any `ambient` profile or square population untouched.

As staff with `manimals.admin.validate` and `manimals.admin.reload`, run
`/ma validate`. Look for `manimals:workshop_pigeon × brass_band: +`.
The ordinary `manimals:pigeon` row should show `-`. A `?` means the model
could not be checked. For missing bones, check the spelling of `part#band/brass`
and reload the updated models and pack. Once validation succeeds, run `/ma reload`.

## 2. Grant, equip and remove

1. As staff with `manimals.animals` and `manimals.admin.grant`, replace `Alex`
   with the online player's exact name and run:

   ```text
   /animals grant Alex workshop_pigeon lesson-1 workshop
   ```

   Use a unique key for each new grant. Retry the same key if you missed the
   reply. `/ma spawn` alone would leave the bird unowned.
2. As Alex (`manimals.animals`, on by default), run `/animals pets`. Copy the
   full UUID beside `manimals:workshop_pigeon` and substitute it for `<id>`
   below. Dismiss any other active companion first: the workshop allows one.
3. Stand on clear, solid ground and run `/animals activate <id>`. Wait for
   the bird to appear. If it stays dismissed, check the owner's pack status,
   space and region permissions before retrying the same UUID.
4. Hold a **gold nugget** in your main hand and run `/animals equip <id>`.
   One nugget leaves the stack. Look at the left foot: `part: band/brass`
   reveals the built-in `part#band/brass` group under `foot_l`. The band moves
   with the foot. `cos#neck@small` on `neck` is a separate attachment point;
   this recipe needs no accessory model.
5. Leave a storage slot empty and run `/animals unequip <id> band`.
   The ring disappears and a nugget returns. Use the slot name `band` here.
   The owner runs both commands, even when a different player issued the grant.

## 3. Optional: aim at two bones

Stop the server. On a clean install replace the generated files in
`plugins/MAnimals/modules/` with [rp-memory.yaml](../examples/pigeon-workshop/modules/rp-memory.yaml)
and [rp-interactions.yaml](../examples/pigeon-workshop/modules/rp-interactions.yaml). On a configured
server, merge the settings and append the two routes to `rp.interactions`.
These switches enable [RP](../features/roleplay.md#profile-gestures)
server-wide; the two routes select only `workshop`. Restart, validate and
let the owner's client load the pack again. Activate the same bird if dismissed.

As the owner, stand close, look down and wait for the bird to stand upright.
Picture a box 0.45 blocks high and wide rising from its feet. The visible head
extends above the box. Aim at the **top of the box** and right-click with
the item in your main hand:

![Side view: click the front of the top face for the head, or the centre for the chest](pigeon-targets.png)

| Item | Aim | Expected response |
| --- | --- | --- |
| Feather | Just inside the front edge, under the beak (`hit#head`) | Petting message with `(head)` |
| Brush | Centre, over the chest (`hit#body`) | Brushing message with `(body)` |

Wait 20 loaded ticks (about a second) between successes. Try the feather on
the chest: the aim prompt means the nearest anchor was wrong or out of range.
The client must report a precise click on the carrier. The anchors supply
world positions for that check; they do not enlarge the clickable body.

Remove the band before finishing, then run `/animals dismiss <id>`. Keep the
species and profile installed while that companion exists so it can load again.
