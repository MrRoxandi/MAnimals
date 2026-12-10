# Models

[BetterModel](https://github.com/toxicity188/BetterModel) 3.8.0 or newer draws the animals. Put the `.bbmodel` files
into `plugins/BetterModel/models/` and run `/bettermodel reload`; players need BetterModel's resource pack.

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

When BetterModel has no model of that name, the animal looks like its vanilla body and the server log has one warning
per model. A [carrier](../configuration/species.md#carrier-bodies) without a model cannot be seen. Models added later
appear after `/bettermodel reload`. Models are taken off the animals when the server stops and put back on start.

## Animations

The movement of an animal picks the animation:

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

Behaviors do not drive the animals yet, so animations that belong to states and moods, such as `eat`, `sleep` or
`walk_scared`, are not played.

## Bone names

A bone named `<type>#<name>` or `<type>#<name>@<size>` is a tag; other bones are ordinary parts of the model. The size
is `small`, `medium` or `large`.

| Type | Example | Meant for |
| --- | --- | --- |
| `cos` | `cos#head@large` | A place where a cosmetic is attached |
| `part` | `part#saddle/leather` | A built-in detail, written `part#<slot>/<variant>` |
| `seat` | `seat#rider` | A seat |
| `fx` | `fx#mouth` | A place for effects |
| `lead` | `lead#neck` | Where the lead is tied |
| `harness` | `harness#back` | Where a cart or a plough is hitched |
| `hit` | `hit#head` | A zone that can be hit or clicked |
| `hide` | `hide#mane` | Bones hidden under a cosmetic |
| `scar` | `scar#flank` | A place for scars and brands |

Only `part` bones do something now: they are hidden, together with the bones inside them. The other tags are for
features that are not there yet.

Give every bone of a model its own name. BetterModel ignores case, so `Head` and `head` are the same bone.
