# Animal memory, gestures and scars

Successful hand feeding and care improve an animal's attitude toward that player. Hits lower it,
including hits from projectiles. Each animal remembers the strongest likes and dislikes, from
−1 to 1. This is separate from its bond with its owner.

Sneak and right-click with a tool. You need management access. Normal feeding takes precedence
on ordinary body clicks. The tools below share one cooldown per player and animal,
measured in ticks while the animal is loaded.

| Tool | Gesture | Effect |
|---|---|---|
| Feather | `pet` | Pet the animal; also raises `petted`. |
| Brush | `brush` | Groom it; also raises `brushed`. |
| Sugar | `treat` | Give one sugar. |
| Book | `inspect` | Read your attitude and the animal's scars privately. |
| Iron nugget | `shoe` | Role-play shoeing. |
| Bundle | `carry` | Pick up an unmounted small animal. |
| Lead | `leash` | Attach one lead. |
| Minecart with chest | `harness` | Role-play adjusting the harness without attaching a cart. |
| Stick | `train` | Role-play a training session. |

Except for inspection, successful gestures also grant trust to a tamed animal. Subscribe to
`rp{action=brush,zone=head}` in a behavior to add reactions. `zone` is the nearest `hit#`
anchor within the hit radius when the client reports an exact click, otherwise `body`.
Use `scar#` bones for initially hidden marks; a severe hit can reveal one permanent mark.
Names persist across unloads and model changes.

Optional `config.yml` sections (defaults below):

```yaml
memory:
  max_players: 16
  hit_penalty: 0.25
  feed_gain: 0.05
  care_gain: 0.1
rp:
  cooldown_ticks: 1200
  trust_gain: 1
  emote_radius: 0
  hit_radius: 0.6
  carry_size: 0.8
scars:
  min_damage: 8
  chance: 0.25
```

Set `emote_radius` to a positive radius in blocks (up to 128) for localized action messages
to nearby players in the same region. `carry_size` limits both width and height in blocks.
Damage is measured after mitigation in health points. Chance ranges from 0 to 1.
