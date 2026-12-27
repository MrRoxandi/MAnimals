# Models

New to Blockbench? [Build a bird from six cubes](../models/README.md), animate it,
test it on Paper and open the four finished pigeons to see how their rigs work.

The built-in cat and other vanilla bodies work without BetterModel or a custom pack.
For custom models and carriers such as pigeons, install
[BetterModel](https://github.com/toxicity188/BetterModel) 3.8.0 or newer. Put the `.bbmodel` files
into `plugins/BetterModel/models/` and run `/bettermodel reload`; players need BetterModel's resource pack.

## Client pack

For custom models, include the assets in one distributed pack. Set its actual UUID in
`plugins/MAnimals/config.yml` and run `/ma reload`. Example:

```yaml
model_readiness:
  pack_id: "ba9e8caf-dbde-4e15-8a38-3964bdd565d3"
```

Send that pack through your pack provider. MAnimals listens for Paper's successful load
response for that UUID. Acceptance, a download in progress and success for another UUID
leave custom models unavailable. Declines, failures and discards revoke access. A missing
response is treated as unknown. Use a fresh UUID when the pack contents change.
After a BetterModel reload, resend the pack: the previous confirmation has expired.
Disconnecting or changing the configured UUID also clears that evidence.

New carriers need a drawable model, any selected texture set, visibility permission and
at least one confirmed viewer within `simulation.lod.simple_radius` (default 96 blocks)
in the destination world. This includes births and releases from storage. A failed
release leaves the stored animal available for retry. `/ma validate` lists
`model_readiness` for model references; check the server log for the refusal reason.
After a failed BetterModel reload, fix the assets and reload BetterModel successfully.

Keep at least one visible bone with textured cubes outside `part#` and `scar#`
groups. Those groups and their children start hidden and cannot supply the entire body.

Existing carriers retain their data when BetterModel or the pack is unavailable.
Only confirmed viewers see a carrier. Changes to that list preserve its tracker and animation.

For vanilla bodies, everyone sees the native mob while **any online player** has
an unknown, pending, declined or failed pack status. BetterModel can hide the native
mob even when it skips a player's custom display. MAnimals therefore removes the
custom tracker until all online players have confirmed the pack again.

Paper applies viewer and backend changes in batches, visiting at most
`simulation.budget.max_animals` bodies every two server ticks. With a limit of
`0`, Paper still checks visibility for one body per batch while animation updates
stay paused. On a busy server it can take several batches to switch appearances.

## Which model an animal wears

A species names a model per stage:

```yaml
model:
  stages:
    baby:  { model: foal }
    adult: { model: horse }
```

`horse` is the file `horse.bbmodel`. BetterModel knows a model by its file name only, so write the name without
folders, using `a-z`, `0-9`, `_` and `.`.

An animal wears the model of the stage it is in, and its model grows smoothly from the `scale` of that stage to the
scale of the next one as the stage passes (see [Stages and growth](../configuration/species.md#stages-and-growth)).
A [breed](../configuration/species.md#breeds) may bring a model of its own for a stage, with its own animations and
hidden `part#` bones.

Models are taken off the animals when the server stops. Existing animals can show their models again
once the backend and client pack are ready.

## Natural colours and skins

The animal keeps its natural `variant` when it wears a cosmetic skin. At spawn or birth, the server
filters variants against the final genes, then chooses one by relative weight (default `1`).
`gene: coat=ab` also accepts `ba`. No eligible entry means the normal breed or species appearance.
Existing animals without a variant keep their appearance. Removing a skin reveals the saved colour.

```yaml
variants:
  slate: { weight: 5, textures: pigeon_rock }
breeds:
  rock:
    variants:
      silver: { weight: 2, textures: pigeon_silver }
skins:
  available:
    festival: { breeds: [rock], model: festival_bird }
```

Species variants are also available to breeds. A breed entry with the same id wins. For larger sets,
use `variants/<species>/<id>.yml` or `variants/<species>/<breed>/<id>.yml`; a file overrides the
corresponding inline fields. Appearance fields inherit in order: species stage, breed, natural colour,
skin. A variant or skin can set `model`, `textures`, `scale`, `roles` and `fallback` for all stages
or override them under `stages.adult`, `stages.baby`, etc. Texture sets are baked BetterModel models
with matching bones. Use `model` for a different silhouette.

## Contextual animation profiles

Copy all four [pigeon models](../models/) to BetterModel, rebuild and [send the pack](#client-pack), then run
`/ma spawn pigeon rock` and `/ma spawn pigeon fantail`. Compare the tail and idle pose, then
startle a bird. The head rises in alarm, the wings open at launch and the landing clip leads
back to the ground cycle. The example uses a carrier, so install the models before spawning it.

![Offline pose preview of the four pigeon variants on the ground and in flight](pigeons.png)

Set `model.profile: birds/pigeon` in a species to load
[animations/birds/pigeon.yml](../../manimals-plugin/src/main/resources/content/animations/birds/pigeon.yml).
See [the annotated rig and pose timings](../models/README.md#6-read-the-finished-pigeon-rig)
and [fit a removable leg band](../models/brass-band.md).
A derived profile can use `extends: birds/pigeon` and replace only selected entries.
The example below requires a model with extra `steps`, `hurry`, `limp`, `paddle`
and `dive` clips. Use the bundled profile unchanged for the four pigeons.

```yaml
extends: birds/pigeon
contexts:
  ground: { walk: steps, walk_fear: hurry, walk_hurt: limp }
  surface: { move: paddle }
  water: { move: dive }
speeds: { ground.walk: 1.8 }
transitions:
  default: { blend: 3t }
  ground.walk -> ground.run: { sync: true, blend: 2t }
  air -> ground: { animation: land, duration: 8t, blend_in: 2t, blend_out: 3t }
layers:
  blink: { clip: blink, bones: [eyes], priority: 3, interval: 4s, enabled_in: [ground.idle, ground.walk] }
markers:
  steps:
    3t: { event: foot_down, sound: minecraft:block.grass.step }
```

The left side of a context entry is a role; the right side is the actual clip name. A breed can set
`roles: { ground.idle: display }`. Actions use the current behavior animation, vertical flight uses
`ascend` or `descend`, and other movement can use `move` or `idle`. The `_hurt` suffix applies during
damage immunity, then the current mood suffix is tried. `idle_variants` lists occasional ground clips.
Speeds are in blocks per second at normal playback; rates are limited to 0.25–4×.

Transition lookup tries the exact role pair, `* -> role`, the context pair, `* -> context`, then
`default`. `sync` waits for a loop boundary; BetterModel 3.8 cannot seek to an arbitrary frame.
`interrupt: true` lets a new destination cut a transition short. A bridge animation needs a positive
`duration`. Layers loop unless `interval` schedules a one-shot. Use `enabled_in: [ground.walk]` to
restrict a layer. On shared bones the highest priority wins; layers do not add rotations together.

Markers are keyed by clip and tick. They send `marker{name=foot_down}` to behavior and can also
play a sound or spawn a data-free Paper `particle`. Give important actions a timeout as in
[dove.yml](../../manimals-plugin/src/main/resources/content/behaviors/dove.yml), where either the
`liftoff` marker or a timer leaves the launch state.
For dropped food, `eat{r=8, bite=ground.eat, contact=6}` starts the clip when the animal reaches
the food. Its `contact` marker sets the bite time, with `6` ticks as the fallback. The goal checks
the food again before taking one item.

## Animations

Without a profile, the movement of an animal picks the animation:

| The body | Animation |
| --- | --- |
| stands | `idle` |
| is faster than `walk_speed` | `walk` |
| is faster than `run_speed` | `run` |
| is in water | `swim` |
| flies and moves (`movement: flying` or `hover`) | `fly` |
| flies in place | `fly_idle` |

The speeds are in [config.yml](../configuration/config.md). When the model lacks an animation, another is played:
`run` becomes `walk`, then `idle`; `glide` becomes `fly`, then `fly_idle`; everything ends at `idle`. A species can
replace links of this chain and can use other names of its model:

```yaml
model:
  animations:
    peck: eat                   # the model's `peck` stands for `eat`
    fallback: { run: fly }      # played when the model has no `run`
```

A standing animal now and then plays one of `idle2` to `idle9`, if the model has any.

For actions such as eating and sleeping, match the animation names in the
[behavior](behavior.md) to the clips in the model.

## Bone names

Name the **group** in Blockbench. `head` is an ordinary bone; `hit#head` is a tagged bone.
Use `<type>#<name>` with an optional `@small`, `@medium` or `@large` suffix. A `part` needs
`<slot>/<variant>` after `#`. Give each bone a unique lowercase name: BetterModel folds case.
See the [worked examples for all nine tags](../models/README.md#bone-tags).

| Group name | What MAnimals does with it |
| --- | --- |
| `cos#neck@small` | [Attach](cosmetics.md) replaces a transparent textured cube on this bone with an accessory. `size_from_bone: true` requests the small model. |
| `part#band/brass` | Starts hidden with its children. A cosmetic with `mode: part` and `part: band/brass` reveals it. |
| `hide#mane` | Normally visible. A cosmetic with `hides: [mane]` hides this subtree while worn. |
| `hit#head` | [Roleplay](roleplay.md#profile-gestures) picks the nearest `hit#` point within `rp.hit_radius` for precise clicks. It creates no damage hitbox. |
| `scar#wing` | Starts hidden with its children. With memory and scars enabled, qualifying damage can reveal a random unused mark and save its name. |
| `seat#rider` | [Riding](riding.md) counts `seat#` bones, with a minimum of one place. The first rider steers. Paper positions passengers on the body. |
| `fx#mouth` | Recognized name only. Marker sounds and particles play at the body location. |
| `lead#neck` | Recognized name only. Leashing uses the native entity. |
| `harness#back` | Recognized name only. [Trailer hitching](riding.md#trailers) uses a cosmetic enabling `harness` and a separate hitch action. |

Keep the same rig across colours. A replacement skin model is checked for missing `cos#`,
`part#` and `seat#` names (ignoring size). Check the other tags and animation masks yourself.
