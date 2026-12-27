# Your first bird in Blockbench

Start with an empty project. By the end of the first five steps you'll have a little
blue bird that nods and looks around on your Paper server. It takes six cubes, one
texture, two short animations and two YAML files. No drawing tablet or code required.

Then open a finished pigeon to see how to fold a wing, time a peck, fit a leg band
and give a flock somewhere to land.

![The six-cube blue bird, its three joint positions and its 32 × 32 texture](first-bird.png)

**Want to see the result first?** Download [workshop_bird.bbmodel](workshop_bird.bbmodel)
using **Download raw file** on GitHub. Open it with **File → Open Model** in
Blockbench. In **Animate**, select `rest` and press Play. Keep that file in
a separate folder so you can compare it with your own project at each step.

1. [Start a project](#1-start-a-project)
2. [Build the bird](#2-build-the-bird)
3. [Paint the six cubes](#3-paint-the-six-cubes)
4. [Animate a nod and a glance](#4-animate-a-nod-and-a-glance)
5. [See your bird on Paper](#5-see-your-bird-on-paper)
6. [Read the finished pigeon rig](#6-read-the-finished-pigeon-rig)
7. [Time a peck and a takeoff](#7-time-a-peck-and-a-takeoff)
8. [Bone tags](#bone-tags) · [Place a flock in a square](#place-a-flock-in-a-square) · [Troubleshooting](#troubleshooting)

## 1. Start a project

Use [Blockbench 5.2.4](https://github.com/JannisX11/blockbench/releases/tag/v5.2.4) on your computer.
You can finish steps 1–4 offline. For step 5 you'll need a private test server,
permission to install plugins and send a resource pack, and a Java Edition client.

1. Choose **File → New → Generic Model**. This format is called `free` inside
   the file. BetterModel reads the Blockbench project directly.
2. Name the project `workshop_bird`. Choose **Per-face UV** for the default UV
   mode. Leave the starting resolution alone; we'll generate a texture to fit.
3. In **Settings**, search for **Embed Textures** and turn it on. For the
   coordinates below, turn **Local Position Values** and **Transform Cubes from
   Center** off. Note your previous settings so you can restore them later.
4. Use **Save Project As** to save `workshop_bird.bbmodel` in a new working
   folder. Keep your editable originals here. Copy finished files to the server.

Find **Edit**, **Paint** and **Animate** at the top. In Edit, the **Outliner**
lists the parts in your scene. A **cube** is a solid you can see and paint.
A **group** is a folder that can move everything inside it. We'll animate these
groups as **bones**. The tree of bones and their joints is the **rig**.

## 2. Build the bird

### Make the first cube

1. In **Edit**, click **Add Group** in the Outliner and rename the folder `body`.
   Select it and click **Add Cube**. Rename the cube `breast`. Drag it onto
   `body` if it isn't already indented beneath it.
2. Select **only the cube**. In the transform fields, enter **Size** `6, 5, 7`,
   then **Position** `-3, 2, -3`. Each triple is **X, Y, Z**. Click each
   number, enter one value and press Enter. Leave rotation at zero.
3. Orbit the view. Your block should straddle the centre line with a gap of two
   units underneath for feet. Its opposite corner is position plus size:
   `(-3 + 6, 2 + 5, -3 + 7) = (3, 7, 4)`.

In this rig, **X** goes across the shoulders, **Y** points up and the beak points
toward **negative Z**. The tail will be at positive Z. The floor is `Y = 0`.
At normal scale, 16 model units correspond to one Minecraft block. Six units
across comes to `6 / 16 = 0.375` blocks. The body in the game still has its own
collision size.

### Add five cubes and two joints

Create a `neck` group inside `body`, then a `head` group inside `neck`. Put each
cube under the group in the first column. Use the same Size and Position fields
as before. The first row is the cube you've already made.

| Parent group | Cube | Size X, Y, Z | Position X, Y, Z |
| --- | --- | --- | --- |
| `body` | `breast` | `6, 5, 7` | `-3, 2, -3` |
| `body` | `leg_l` | `1, 2, 2` | `-2, 0, -1` |
| `body` | `leg_r` | `1, 2, 2` | `1, 0, -1` |
| `neck` | `collar` | `4, 2, 3` | `-2, 6, -4` |
| `head` | `crown` | `4, 3, 4` | `-2, 8, -5` |
| `head` | `bill` | `2, 1, 2` | `-1, 8, -7` |

```text
body                        group
├── breast                  cube
├── leg_l                   cube
├── leg_r                   cube
└── neck                    group
    ├── collar              cube
    └── head                group
        ├── crown           cube
        └── bill            cube
```

### Put each hinge in the right place

A **pivot** is the point that stays put when a bone turns. Select the **folder**
and use **Pivot Tool** and the **Pivot Point** fields. Keep **Move Pivot Values
Directly** off. Enter these positions with all rotations still zero:

| Group | Pivot X, Y, Z | Why here? |
| --- | --- | --- |
| `body` | `0, 5, 0` | Near the centre of the breast. |
| `neck` | `0, 6, -2` | Where the collar enters the breast. |
| `head` | `0, 8, -3` | Under the skull, just above the collar. |

These are positions in the whole project. For example, `head` is two units
above `neck` and one unit farther forward. Its pivot field still reads
`0, 8, -3`. Once the neck bends, the head's **local** axes turn with it.
Local X tips the beak up or down, Y turns it sideways and Z tilts one eye
toward the ground.

**Check:** In Edit, rotate `head` 20° around Y. Both crown and bill should turn;
the collar should stay put. Undo. Rotate `neck` a little around X. The collar,
crown and bill should travel together. Undo again. If the beak swings in a
wide circle, check the selected folder's pivot before changing any cube.

## 3. Paint the six cubes

A texture is a flat image. A **UV** tells each face which rectangle of that
image to wear. Think of cutting a paper pattern for a box: the front, back,
two sides, top and bottom each need a piece.

1. In Edit, select all six cubes. In **Textures**, click **Create Texture**.
   Name it `workshop_bird` and choose **Texture Template**. Enable **Rearrange
   UV** and **Power-of-2 Size**. Leave **Box UV** and **Keep Multi Texture
   Occupancy** off. Use the `16x` pixel density for one pixel per model unit.
   Confirm. Blockbench arranges the faces and assigns the new image to them.
2. Select `breast` and click one face. Look for its rectangle in the **UV**
   panel. The front is 6 × 5 units, a side is 7 × 5, and the top is 6 × 7.
   A rectangle may be rotated on the sheet. Zoom in until you can count pixels.
3. Switch to **Paint**. Choose **Paint Bucket**, set **Fill Mode** to
   **Element** and fill the breast slate blue (`#617EA0`). Fill the collar
   teal (`#33766F`), the crown dark blue (`#405675`), the bill orange
   (`#EFA047`) and both legs pink (`#C56A70`). Orbit to reach the other leg.
4. Switch to a one-pixel brush at full opacity. Paint a dark eye on each side
   of the crown, one pixel back from the beak end and one down from the top.
   Use **Face** fill mode if you want to lighten just the front of the breast.

The finished project packs the faces by hand onto a 32 × 32 sheet. A generated
template can put them in different places. Select the face on the bird to find
its rectangle instead of copying the eye's location from the picture.

**Check:** Change one eye to white for a moment. If both eyes change, their
rectangles overlap. Undo, then move one face to unused space in the UV panel
and repaint it. Regenerating a template after painting can rearrange the whole
sheet, so save a copy first.

Save the texture if prompted, then **Save Project**. Open a copy of the
`.bbmodel` in a text editor and search for `data:image/png;base64,` under
`textures`. The long string is the embedded PNG. A path to a PNG on your
computer alone won't travel to the server. Close the text editor without
editing the file.

## 4. Animate a nod and a glance

A **clip** is one named animation. A **keyframe** records a value at one time.
Blockbench fills in the values between keys. We'll keep the neck and head on
different clips so the bird can look around while nodding.

### Nod: `rest`

1. Switch to **Animate**. In **Animations**, click **Add Animation**. Name it
   `rest`, choose **Loop Mode → Loop** and set **Snapping** to `20`. Confirm.
   Set **Animation Length** to `1.00` second on the timeline.
2. Select the `neck` group. Expand its timeline tracks. **Position** slides a
   bone, **Rotation** turns it around its pivot and **Scale** stretches it.
   We'll use only **Rotation**, in degrees.
3. Put the playhead at the very start. Click **+** on the Rotation row.
   Select the new diamond and enter `0, 0, 0` in the keyframe's X, Y, Z fields.
   Use **Linear** interpolation so it's easy to check the halfway pose.
4. Click the ruler at `0.50` seconds, add another Rotation key and set
   `-8, 0, 0`. At `1.00` seconds add a third key at `0, 0, 0`. Check each
   diamond's time if the ruler is crowded. The first and last poses match.
5. Press Play. The beak should dip and come back once a second. Pause and drag
   the playhead to `0.25`: the neck should be halfway down, at `-4°`.

### Glance: `scan`

Create another looping animation called `scan` with Snapping `20` and length
`2.00` seconds. Select **head**. Add Rotation keys as above; only Y changes.

| Seconds | Tick at normal speed | X, Y, Z in degrees |
| ---: | ---: | --- |
| 0.00 | 0 | `0, 0, 0` |
| 0.50 | 10 | `0, 25, 0` |
| 1.00 | 20 | `0, 0, 0` |
| 1.50 | 30 | `0, -25, 0` |
| 2.00 | 40 | `0, 0, 0` |

**Check:** Preview each clip alone. `scan` turns the head both ways without
moving the legs. Scrub across the end of each loop; a jump usually means the
last pose or the clip length differs from the intended endpoint. Save the
project again, reopen it and check that both clips and the paint are still there.

## 5. See your bird on Paper

Use an empty test world and join alone for the first check. We'll put your
model on a normal chicken. If the client pack is missing, you can still find
the chicken. The workshop uses its own names throughout; leave `pigeon.yml`,
`dove.yml` and `birds/pigeon.yml` alone.

### Install the model

1. Follow the [MAnimals 0.3.0 source build quick start](../../README.md#quick-start)
   with Java 25 and Paper 1.21.11. With the server stopped, put the MAnimals
   jar and [BetterModel 3.8.0 for Paper](https://github.com/toxicity188/BetterModel/releases/tag/3.8.0)
   in `plugins/`. Start once to create the folders. Check that both plugins enabled.
2. Copy `workshop_bird.bbmodel` to `plugins/BetterModel/models/`. Use a unique
   filename across all folders and packs. BetterModel looks up `workshop_bird`
   by the filename without `.bbmodel`.
3. If you also want the finished birds, copy these four files into the same
   folder now so you only need one pack build:
   [rock](pigeon_rock.bbmodel), [silver](pigeon_silver.bbmodel),
   [fantail](pigeon_fantail.bbmodel) and [pied](pigeon_pied.bbmodel).
   On GitHub, download each **raw file**.
4. As an operator run `/bettermodel reload`. Wait for a successful reload and
   check the log for skipped models or textures. With BetterModel 3.8's default
   ZIP settings the output is `plugins/BetterModel/build.zip`. If your setup
   differs, check `pack-type` and `build-folder-location` in BetterModel's config.

### Tell MAnimals what to draw

Create these two new files under `plugins/MAnimals/`. Create the folders if
needed. Use spaces for indentation. If these names are already taken, choose
fresh names and update the references as well.

Download [species/workshop_bird.yml](../examples/first-bird/species/workshop_bird.yml)
or paste the following into that file:

```yaml
config-version: 2
name: Workshop Bird
body: { type: CHICKEN, movement: ground }
model:
  profile: workshop_bird
  stages:
    adult: { model: workshop_bird }
```

Download [animations/workshop_bird.yml](../examples/first-bird/animations/workshop_bird.yml)
or paste the following into that file:

```yaml
contexts:
  ground:
    idle: rest
    walk: rest
    run: rest
layers:
  look_around:
    clip: scan
    bones: [head]
    enabled_in: [ground.idle]
    priority: 2
```

Read this from the animal to the screen:

- The **species filename** gives you `/ma spawn workshop_bird`. Its `adult`
  stage chooses the `.bbmodel`. This species has no custom roaming behavior.
- `model.profile` chooses a file in `animations/`. This is separate from the
  [individual profile](../configuration/profiles.md) that controls permissions
  and gameplay. You don't need `--profile` for this exercise.
- `ground.idle` is a **role**: standing on land. `rest` is the actual clip name.
  We reuse the nod if the chicken moves. Replace `walk: rest` with `walk: strut`
  once you've made a walking clip.
- `look_around` is a **layer**. While idle it plays `scan` on the `head` bone.
  The head still inherits the neck's nod. If two clips turn the same bone, the
  higher priority wins; their angles don't add up. Here you should see two nods
  per glance cycle.

### Send the client pack

The `.bbmodel` stays on the server. The client downloads the generated **resource
pack**. MAnimals checks the UUID of the pack the client successfully loaded.
Giving the server a UUID by itself sends nothing.

If you already use a pack provider, merge the generated assets into the pack
you distribute. Use its actual UUID below. For a fresh test server, here's one
way to send a single pack with [Paper's server.properties](https://docs.papermc.io/paper/reference/server-properties/):

1. Host the finished ZIP at a direct HTTPS download URL reachable from the
   player's computer. Test the link: it should download the ZIP without a login
   or a web page. The ZIP should have `pack.mcmeta` at its top level.
2. Generate a fresh UUID and calculate the SHA-1 of the **distributed ZIP**.
   For example, in PowerShell in the server folder, run `[guid]::NewGuid()`
   and `(Get-FileHash .\plugins\BetterModel\build.zip -Algorithm SHA1).Hash.ToLowerInvariant()`.
   If you merged packs, use the path to the merged ZIP instead.
3. Stop the test server. Set these entries in `server.properties`, replacing
   all three example values. Use the UUID in both files; the 40-character hash
   belongs only in `resource-pack-sha1`.

   ```properties
   resource-pack=https://example.org/workshop.zip
   resource-pack-id=ba9e8caf-dbde-4e15-8a38-3964bdd565d3
   resource-pack-sha1=REPLACE_WITH_THE_SHA1_OF_YOUR_ZIP
   ```

4. Set the same ID in `plugins/MAnimals/config.yml`. Edit the existing section
   if present:

   ```yaml
   model_readiness:
     pack_id: "ba9e8caf-dbde-4e15-8a38-3964bdd565d3"
   ```

5. Start the server. From the console, run `ma validate workshop_bird` and
   `ma preview workshop_bird`. Check for a `CHICKEN` body, ground movement,
   an adult stage and an installed `workshop_bird` model. Resolve any errors,
   then run `ma reload`. Validation and preview alone don't publish edits.
6. Join, accept the pack and wait for loading to finish. Run `/ma doctor`
   **as the player**. Look for `backend=available`, the same `pack_id` and
   `viewer=READY`. The console reports `viewer=console`.
7. Stand on clear ground, run `/ma spawn workshop_bird` and step back.
   Point at it and run `/ma inspect`. The species should be `workshop_bird`.
   Watch the bill for a few seconds. You should see the nod and the glance.

**On the next edit:** For YAML alone, validate and run `/ma reload`. For a model
or paint change, copy the saved project again, run `/bettermodel reload`, rebuild
and publish the pack with a fresh UUID and hash, and update the matching settings.
Restart for `server.properties` changes. **Every BetterModel reload clears pack
confirmation**, even if the ZIP stayed the same. Resend through your provider
or reconnect for a join-time pack. Check `/ma doctor` again.

## 6. Read the finished pigeon rig

Open a **copy** of [pigeon_rock.bbmodel](pigeon_rock.bbmodel). These projects
use the Generic `free` format, a 128 × 128 embedded texture and the older
Blockbench `4.10` file layout. Blockbench 5.2.4 converts older animation axes
when opening them. Compare poses in the editor; copying raw rotation numbers
between file versions can reverse a turn. Save to a new file to keep the original.

Expand `body`. Recognize `neck → head`? Now find the moving feet, two wing
segments on each side and the tail. Here are some pivots to try in Edit.
Undo each test before trying the next.

![Rock dove with moving joints in green and five tagged groups in orange](pigeon-rig.png)

| Group | Pivot X, Y, Z | Test |
| --- | --- | --- |
| `neck` | `0, 6, -2` | Bend forward. The head comes along. |
| `head` | `0, 8, -3` | Turn sideways. The bill and both eyes follow. |
| `wing_l` | `-2.5, 6.8, -1.5` | Rotate around Z. The entire left wing opens from the shoulder. |
| `tip_l` | `-2.94, 4.4, 1.8` | Fold the outer section. The shoulder stays still. |
| `foot_l` | `-1.34, 2.7, 0.3` | Swing the foot. The band follows the leg. |
| `tail` | `0, 4.7, 4` | Tip up the feathers at their base. |

The orange dots are positions **inside** the model, projected onto this view.
For example, `hit#body` shares the body's pivot. The dot on the folded wing
marks the chest behind it. Rotate the view to check depth.

For the other wing, `wing_r` starts at `2.5, 6.8, -1.5`. Try equal and opposite
Z rotations at the two shoulders. If one wing opens and the other folds against
the body, check the signs before moving the pivots.

With all four files installed and the [pack confirmed](#send-the-client-pack),
run `/ma spawn pigeon rock` and `/ma spawn pigeon fantail` on open ground.
The [pigeon species](../../manimals-plugin/src/main/resources/content/species/pigeon.yml)
uses a **carrier**, a body that needs a working custom appearance. Its configured
hitbox is 0.45 blocks wide and 0.65 high. The invisible pig that carries the
model scales equally in every direction, so the smaller measurement sets the
actual size: a cube **0.45 blocks on each side**. The bird's head can stick
out above it. Model dimensions and tags don't resize it.

| Breed | Adult model | Possible colours | Standing clip |
| --- | --- | --- | --- |
| `rock` | `pigeon_rock` | blue or `pigeon_silver` | `rest` |
| `fantail` | `pigeon_fantail` | pearl or `pigeon_pied` | `display` |

![The two rock dove colours and the two fantail colours standing and in flight](../features/pigeons.png)

The command selects a breed; the colour is rolled separately.
`textures: pigeon_silver` refers to another baked model with matching bones. BetterModel
substitutes the items on matching bones while keeping the original rig. Use
`model` for a new silhouette. Keep the same names, pivots, tags and clip
coverage when making colour copies. See [variants and skins](../features/models.md#natural-colours-and-skins).

### Try painting a feather patch

1. Save a copy of `pigeon_rock.bbmodel`. In **Edit**, expand `body → neck →
   head → hit#head`. Select the `crown` cube and its **East** face in the UV
   panel. The whole texture is 128 × 128 pixels, but that side of the head
   uses just **6 × 5 pixels**. Zoom in until you can count them.
2. Switch to **Paint**. Use the colour picker to sample the lighter blue on
   top of the head. With a one-pixel pencil, paint two connected pixels near
   the upper back corner of the cheek. Rotate the bird. The other cheek
   changes too: the **West** face uses the same rectangle in reverse.
3. Zoom out until the bird is about the size of your thumb. Can you still
   pick out the eye, the green collar and the two dark bars on the folded
   wing? Try scattering individual highlights across the cheek, then undo
   them and compare. A few connected pixels keep the pattern visible from
   across a square.

## 7. Time a peck and a takeoff

Open the [pigeon animation profile](../../manimals-plugin/src/main/resources/content/animations/birds/pigeon.yml)
alongside the [dove behavior](../../manimals-plugin/src/main/resources/content/behaviors/dove.yml).
The behavior decides when to eat or flee. The profile chooses the motion and
signals when a pose is reached. The following lines are a reading aid; the
complete profile is already bundled.

![Nine poses with playback times, from a glance and a blink to landing and sleep](pigeon-poses.png)

Select one clip at a time in Blockbench and scrub to the time under its picture.
These are times in the **source** clip. `speeds: { ground.walk: 1.8 }` sets
the walking speed in blocks per second at which `strut` plays normally.
While walking, divide the bird's horizontal speed by 1.8: at 0.9 blocks per
second the legs move at half speed; at 1.8 they move at normal speed.

```yaml
contexts:
  ground: { eat: peck, alert: alert, launch: launch }
markers:
  peck:
    6t: { event: contact }
  launch:
    4t: { event: liftoff, sound: minecraft:entity.parrot.fly }
```

1. Pick `peck` in Animate. Drag the playhead to `0.30` seconds. At normal
   speed, `0.30 × 20 = 6` ticks. Check the lowest point of the bill from
   the side. If you retime a peck, move the contact pose and its marker
   together. Use the **clip name** (`peck`) as the marker key. The role
   (`ground.eat`) belongs in the behavior.
2. Trace `eat{r=8, bite=ground.eat, contact=6}`. At food, the goal requests
   `ground.eat`, which resolves to `peck`. The `contact` marker supplies the
   bite time; `contact=6` is the fallback. Actual feeding rechecks the food.
   The square uses `visual-forage`, so a peck there leaves the dropped item alone.
3. Walk within three blocks of a calm pigeon. Its `alarm` state requests
   `ground.alert`. Watch the neck stretch and the head rise. At the start
   of that state the bird sends `depart` to its flock within 12 blocks.
   The lookout has a four-tick pause before `launch`. Birds receiving
   `depart` and birds taking damage can go straight to `launch`.
4. Pick `launch`. Scrub to `0.20` seconds, or tick 4 **of this new clip**. The marker sends
   `marker{name=liftoff}` to the behavior. Its launch state can now enter
   `flee`; `after: 10t` gives it a way out if the event never arrives.
   Lifting a bone in the editor alone doesn't lift the entity.
5. Compare the airborne clips `flap`, `climb` and `glide`. On return, the
   `air -> ground` transition plays `land` for `8t` (0.40 seconds) with
   `blend_in: 2t` and `blend_out: 3t`. Those fades smooth the changes at
   each end. Watch the feet as the ground loop resumes.

Two **layers** can add movement during `ground.idle` and `ground.walk`.
`head_turn` plays `scan` on `[head]`. Every four seconds `blink` plays
on `[eyes]`. Expand `head → eyes` and scrub `blink` to `0.05` seconds:
the eyes flatten vertically while the bill stays still. Moving the bill
into `eyes` would squash it too. Both layers use `enabled_in` to leave the
head free during a peck. `preen` is an occasional idle variant, while
`roost` is the sleep loop. Put gameplay markers on the
main clip: the marker clock follows the main sequence. Layers have no marker clock.

For a new profile, map every role you intend to use. For example, a stage
can specify `fallback: { ground.run: ground.walk }` to try the walking role
if its assigned run clip is absent. A misspelled clip may leave a still pose.
Older species **without** `model.profile` use [the legacy animation rules](../features/models.md#animations):
`model.animations` maps **clip to standard name** (`peck: eat`), the reverse
of a profile's `eat: peck`. Keep the two mapping directions separate.

## Bone tags

Use a new child **group** for each tag. Keep the moving parent (`head`,
`wing_l`, etc.) so existing keyframes and layer masks still match. Use
unique lowercase names and check punctuation after saving. `#` separates
the type from its name. An optional size is `@small`, `@medium` or `@large`.
Quote tag strings in YAML. The [quick reference](../features/models.md#bone-names)
lists what each one does.

Find these paths in any finished pigeon:

```text
body
├── hit#body
├── neck
│   ├── cos#neck@small
│   └── head
│       ├── eyes
│       └── hit#head
├── foot_l
│   └── part#band/brass
└── wing_l
    └── scar#wing
```

For an exact match, select the folder in **Edit** and compare its **Pivot**
fields with this table. The numbers are model coordinates in the rest pose.
Leave each cube in the group that should control it.

| Group | Pivot X, Y, Z | Contents in the finished project |
| --- | --- | --- |
| `hit#head` | `0, 9.7, -3.7` | `crown`; the eyes are in the neighbouring `eyes` group. |
| `hit#body` | `0, 5, 0` | `breast`, `bib` and `crop` move together as the bird breathes. |
| `cos#neck@small` | `0, 7.25, -4.9` | `socket`, a transparent cube a quarter of a unit on each side. |
| `part#band/brass` | `-1.34, 1.08, 0.315` | `anklet`, the removable ring. |
| `scar#wing` | `-3.56, 5.55, -0.56` | `nick`, the lighter mark on the folded wing. |

### `part#`: put a brass band around a leg

Under `foot_l`, `part#band/brass` contains the wearable geometry. When making
your own, fit a thin painted cuff just outside the leg. Scrub `strut` and
`launch` with it visible in the editor. It should follow the leg without
covering the toes. Keep the foot itself outside the band group.

MAnimals initially hides the entire `part#` subtree. A species needs a `band`
slot and a cosmetic needs a matching render, `{ mode: part, part: band/brass }`.
For an in-game test use the [optional managed bird workshop](brass-band.md).
The player needs management access. A staff spawn alone doesn't give ownership,
and ambient pigeons don't have a wardrobe.

### `cos#`: hang a separate accessory

Make `cos#neck@small` a child of `neck`. Put its pivot where the pendant should
hang. For the six-cube bird, try `0, 7, -4` at the front of the collar. Keep
the bone aligned with the parent. Give this group a small, **textured** cube:
for example, size `1, 1, 1`, position `-0.5, 6.5, -4.5`. Map all six faces to
a fully transparent area of the atlas. Leave the cube enabled for export.
An empty attachment group gives BetterModel no display to replace. An opaque
placeholder leaves a little box on the bare bird.

For a pendant, put all its visible cubes on **one** bone in a separate
`pendant.bbmodel`. Place the hanging point at its origin. An example render
inside a [cosmetic definition](../features/cosmetics.md) is:

```yaml
mode: attach
bone: "cos#neck"
model: pendant
size_from_bone: true
fit: { offset: [0, 0, 0], scale: 1.0 }
```

Install the accessory models in BetterModel too. The bone matches without
the size suffix. Here it requests `pendant_small`; in general the search is
exact size, nearest smaller, nearest larger, then the unsuffixed model.
`@small` alone doesn't scale a model. Adjust offset and scale with `fit`;
build rotation into the accessory. The adapter uses the first nonempty bone
item, so splitting the pendant over several bones can lose parts.

### `hit#`: tell a head click from a body click

Put `hit#head` inside `head`, near the centre of the skull, and `hit#body`
inside `body`, near the breast. On the workshop bird try `0, 9.5, -3` and
`0, 4.5, 0`. The points move with their parents. They don't create extra
collision boxes or cause headshot damage.

In the [managed pigeon exercise](brass-band.md#3-optional-aim-at-two-bones),
the feather route uses `zone: head` and the brush route uses `zone: body`.
Both [roleplay gestures](../features/roleplay.md#profile-gestures) require a precise click.
The closest `hit#` point within `rp.hit_radius` (default 0.6 blocks) wins.
While the pigeon is upright, look down at the top face of the carrier.
Aim just inside the front edge under the beak for `head`, then at the centre
of the same face for `body`. A click on the crown itself may miss the carrier.
This needs a live model, a click on the entity and the required access.
For a vanilla-only animal, omit the zone requirement.

### `scar#`: reveal a lasting mark

Place a narrow strip of lighter feathers just above the left wing surface in
`wing_l → scar#wing`. Hide and show that folder in the editor to compare the
two appearances. In game the mark starts hidden. With `rp-memory` and `scars`
available and allowed, qualifying damage has a chance to reveal a random
unused mark. The saved name survives a model change, so keep `scar#wing` on
other colours. A hit near the wing doesn't select the wing scar.

### `hide#` and `seat#`: fit a saddle on a larger animal

On a horse, put only the strands that clip through a saddle in `hide#mane`.
Use `hides: [mane]` on the saddle cosmetic. Those strands show on the bare
horse, disappear with the saddle and return on removal. The saddle itself can
live in `part#saddle/leather`; keeping the two groups separate lets one appear
while the other disappears.

On a mount intended for two riders, add distinct `seat#rider` and
`seat#passenger_1` groups. [Riding](../features/riding.md) counts two places.
Zero or one seat tag gives one place. The first rider steers; renaming or moving
the groups doesn't change that order or reposition passengers. Paper places
them on the body. Species riding settings and access checks still apply.

### `fx#`, `lead#` and `harness#`: names you can reserve

These names are accepted by the parser. The built-in mechanics don't read
their pivots:

- Put `fx#mouth` near a drake's snout as a reference for an addon. A marker
  such as `4t: { event: puff, particle: CLOUD }` emits at the **body**.
  A mouth effect needs an addon to look up that bone's world transform.
- `lead#neck` can mark a horse's halter. Attaching a lead uses the native
  animal; moving the group won't move the leash endpoint.
- `harness#back` can mark a draft horse's hitch. A working cart needs a worn
  cosmetic with `enables: [harness]` and an addon calling
  [the trailer hitch operation](../features/riding.md#trailers). Use
  `part#harness/collar` for the visible collar.

## Place a flock in a square

The word **anchor** can mean two different points. A neck attachment follows
one bird and uses model units. A **habitat anchor** stays in the world and
uses block coordinates. Turning a wing never changes where a flock can spawn.

![Side view: stone at Y 64, feet at Y 65 and the centred point at 24.5, 65, 8.5](landing-spot.png)

1. Install the four finished models and confirm the pack. Copy
   [ambient.yml](../examples/optional/profiles/ambient.yml) into
   `plugins/MAnimals/profiles/` and [city_square.yml](../examples/optional/populations/city_square.yml)
   into `plugins/MAnimals/populations/`. Keep these separate from managed pets.
2. Set `habitat.world` to your exact world name. Stand on a full stone block.
   If the **floor block** is `(24, 64, 8)`, the air block at your feet is
   `(24, 65, 8)`. If you're already reading the **feet** coordinates from
   the debug screen, use that block Y directly.
3. Under `habitat.anchors`, the entry is
   `pigeon_roost_01: {x: 24, y: 65, z: 8, weight: 3}`. The server centres
   X and Z, so the standing point is **(24.5, 65, 8.5)**. Weight influences
   selection; it doesn't place three birds on one spot. Adjust every anchor
   to a separate clear location and list the floor materials under `surfaces`.
4. Run `/ma validate`, `/ma reload`, then `/ma population list`. On a clear
   day, keep the square loaded and stand about 20 blocks away. For example,
   `(24.5, 65, -11.5)` is 20 blocks from that first anchor. The sample needs
   a living, non-spectating viewer within 48 blocks and keeps spawns at least
   12 blocks from players.
5. Run `/ma population preview city_square` for a read-only check, then
   `/ma population inspect city_square` for actual counts and the last result.
   Allow time for groups to arrive. Walk toward the birds, watch them launch
   and step away to give them room to return. A manual `/ma spawn` creates an
   individual outside the population and doesn't reserve a roost.

For distances, weather, group sizes and delays, see [ambient populations](../configuration/populations.md).

## Troubleshooting

| Symptom | First check |
| --- | --- |
| Beak stays behind or swings in an arc | Check `bill` is in `head`, then inspect the **group** pivot at `0, 8, -3`. Reset accidental Edit rotations before adding keys. |
| One face is blank or mirrored | Select that face in Edit. Check its texture assignment, UV rectangle and orientation. Check for an embedded PNG after saving. |
| Looks fine in Blockbench but the server skips it | Check the BetterModel reload log, unique filename and embedded texture. Keep visible textured cubes outside `part#` and `scar#` subtrees. |
| `/ma validate` reports `BACKEND_UNAVAILABLE`, `MISSING_MODEL` or `MISSING_TEXTURES` | Check plugin startup, the last successful BetterModel reload and all selected model and colour files. Omit `.bbmodel` in YAML. |
| `PACK_UNCONFIGURED`, `UNKNOWN` or `PENDING` | Compare the distributed UUID with `model_readiness.pack_id`. Wait for a successful load. Acceptance or downloading alone doesn't count. |
| `DECLINED` or `FAILED` | Check the client's server-pack preference, direct URL, ZIP and hash. Resend and run `/ma doctor` in game. |
| I see a chicken even with `viewer=READY` | Every online player must confirm for a vanilla body to switch. Check other players, then allow time for batched updates. |
| A pigeon won't spawn or another player can't see it | A carrier needs a drawable appearance, permission and a confirmed nearby viewer in that world. Only confirmed viewers see it. Check the [client pack rules](../features/models.md#client-pack). |
| Bird stands still or never glances | Check `model.profile`, clip spelling, `enabled_in`, bone names and priorities. Ensure `scan` keys the `head` group. Validate and reload the YAML. |
| A tag or accessory fails validation | `MA-COS-011`: check tag syntax. `MA-COS-010`: check required bones on each applicable stage. `MA-COS-020`: check replacement skin tags or texture model. |
| No flock appears | `UNLOADED`: load the area. `UNSAFE`: check floor, air and occupants. `VIEWER_UNCONFIRMED`: check the nearby client's pack. Check weather, time and the next attempt in [population diagnostics](../administration/commands.md#population-diagnostics). |

For a live animal, `/ma explain <uuid>` shows its behavior and presentation.
For changes on disk, use `/ma validate` before `/ma reload`. A failed content
reload keeps the previous content active. See the [command reference](../administration/commands.md).
