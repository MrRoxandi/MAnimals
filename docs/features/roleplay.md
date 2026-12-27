# Animal memory, gestures and scars

**Off by default.** Set `enabled: true` in the [module files](../configuration/modules.md)
`rp-memory.yaml`, `rp-interactions.yaml` and `rp-documents.yaml`, then restart
the server. This enables player memory, scars, gestures, emotes,
professions, pack animal interactions, passports, journals and theft checks.
Taming and pet commands work without it. Existing RP settings alone do not enable RP.

## Character ownership

By default ownership uses the player's UUID. A server addon can register an
[identity provider](../api/README.md#character-integration) to bind **new**
companion grants, stray adoptions and explicit transfers to the recipient's
active character. This works independently of the gesture and document modules.
No character plugin or economy is required. Existing animals, ordinary taming
and promotion of an already owned animal retain their account ownership.

The owning account must have the right character selected. If the provider
is missing or cannot confirm that selection, character-bound pets stay
inaccessible. Restore the provider and select the original character. Changing
roles never transfers a pet. Both sides of `/animals transfer` must keep their
selection until the transfer is applied. All characters share the account's
collection limit, active slots and starter entitlement.

For temporary care, grant the other account the required [access right](ownership.md).
The provider must also approve that character's custody for the action. This
does not grant ownership, passport issuance, transfers or a personal home.

Successful hand feeding and care improve an animal's attitude toward that player. Hits lower it,
including hits from projectiles. Each animal remembers the strongest likes and dislikes, from
−1 to 1. This is separate from its bond with its owner.

## Profile gestures

Enable `rp-memory` and `rp-interactions` on the server and in the profile.
Gestures also need `ownership` and its dependency `taming` for access checks.
The bundled `companion` profile requests these when available. Put your routes
in `modules/rp-interactions.yaml`, for example:

```yaml
enabled: true
rp:
  interactions:
    - {profile: companion, gesture: sneak, item: minecraft:feather, action: pet, cooldown_ticks: 100}
    - {profile: companion, gesture: click, item: minecraft:salmon, action: feed}
    - {profile: companion, gesture: sneak, item: minecraft:brush, action: brush, emote: rp.brush}
    - {profile: companion, gesture: sneak, item: minecraft:bundle, action: carry}
    - {profile: companion, gesture: sneak, item: minecraft:lead, action: leash}
    - {profile: companion, gesture: sneak, item: minecraft:book, action: inspect, permission: clinic.inspect}
```

`click` means right-click while standing; `sneak` requires sneaking. Only the
main hand triggers an action. Use one route per profile, gesture and provider
item reference. A custom item provider takes precedence over its vanilla base.
An explicit route handles the click before ordinary feeding and tools, including
on denial. Unknown profiles, invalid actions and conflicting routes reject reload.

Without explicit routes, other RP profiles keep the neutral sneak tools
(feather, brush, book, bundle and lead). Adding a route replaces those defaults
for that profile. `legacy` keeps all unmatched [legacy tools](#legacy-tools).

To remove a lead you hold, right-click the animal with an empty main hand.
You must still have management access, including character custody if required.
Remove the lead before recalling or dismissing a companion.

`feed` needs feeding access and a food in the species' diet. It uses normal
food consumption, taming and trust rules. Other actions require management access.
`permission` adds a check. `zone: head` requires a precise click near `hit#head`
on a tracked model; omit it for vanilla bodies. `emote` names a translation key
in `lang/` (default `rp.<action>`). The actor sees success or a refusal. Set
`emote_radius` for bystanders. Successful actions share the same player–animal
cooldown; `cooldown_ticks` overrides the duration set by that action.

Clinic or shelter plugins can cancel `AnimalInteractionEvent` before a configured
action. Check `actor`, `definition` and `zone` on the animal thread. The handler
checks access again after listeners return. Use the existing `rp` behavior event
for successful actions. For residence assignments see [homes](companions.md#home-and-travel).

## Legacy tools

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

## Passports and brands

Sneak and right-click your animal with **one sheet of paper** in your main hand. The passport
shows the animal ID, its owner's UUID (the brand) and up to 50 recent life events in game ticks.
Present it again to refresh the journal. If you lose it, present one blank sheet
to reissue it. Reissue is recorded in the journal and invalidates the previous copy.

A matching `sneak` gesture on blank paper takes precedence over issuing or
reissuing a passport, even if the gesture is denied. Choose another tool if
you need both actions. Sealed passports still go through document validation.

For companions, enable `rp-documents: true` under the profile's `capabilities`
to issue papers. Use `/animals transfer <id> <player>` to transfer an active
companion; a document alone cannot override its collection record.

To sell an ordinary animal, hand the passport to the buyer. **The buyer completes the transfer by
presenting it to the same animal** with the same gesture. Dropping the item or putting it in a
chest does not change the owner. The new owner must have room under their animal limit.
Previous access grants are cleared; the animal's name and journal stay with it.

Without a passport, a stranger can only lead the animal away by sneaking with a lead in a
region allowing `manimals-theft`. This is off without a protection provider. Taking the lead
does not convey ownership or change the brand. Addons can cancel `AnimalTheftEvent` or
observe completed transfers through `AnimalOwnershipTransfer`.
