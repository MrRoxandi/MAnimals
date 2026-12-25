# Switch mechanics on or off

On the first successful startup MAnimals creates `plugins/MAnimals/modules/`.
Each built-in mechanic has a `<name>.yaml` file. Set `enabled` to `true` or
`false` without quotes, then **restart the server**. Existing files are left
alone. For example, to disable riding, edit `modules/riding.yaml`:

```yaml
enabled: false
```

`/ma reload` applies settings and logs any switches waiting for a restart.
`/ma validate` checks the files against the currently active modules. A bad
switch or an unexpected top-level section rejects the new configuration.
After a failed reload the last good revision stays active. On an invalid
first start, correct the reported error and restart.

## Settings and upgrades

Keep server-wide settings such as `db` and `storage.flush` in
[config.yml](config.md). You can override individual settings in the
corresponding module file. Keep the section name. For example, in
`modules/pet.yaml`:

```yaml
enabled: true
pet:
  commands:
    follow: 10
```

This changes the trust needed for `follow`. Maps merge recursively with
`config.yml`; a supplied list or scalar replaces the old value. Settings
specific to a species, breed, behavior or cosmetic stay in its content file.

For a missing file, the three `rp-` switches take their initial value from
`rp.enabled` (default `false`), and each bridge uses `bridges.<plugin>`
(default `true`, lowercase plugin name). Other switches default to `true`.
Once a file exists, its `enabled` value takes precedence. To enable the full
[roleplay](../features/roleplay.md) set, turn on `rp-memory`,
`rp-interactions` and `rp-documents`, then restart.

## File names and dependencies

Use the names below with the `.yaml` extension. A missing dependency keeps
its dependants inactive without rewriting their switches. For example, turning
off `taming` also disables `ownership`, `storage`, `pet` and `riding`.

| Name | Optional sections in the file | Requires |
|---|---|---|
| `animation`, `behavior`, `card`, `emotions`, `feeding`, `herd`, `needs`, `personality`, `simulation`, `stations`, `taming` | The section with the same name | — |
| `genetics` | `traits` | — |
| `ownership` | `limits`, `owners_index`, `whistle` | `taming` |
| `pet` | `pet` | `taming`, `ownership`, `behavior` |
| `cosmetics`, `drops`, `growth`, `health` | — | — |
| `reproduction` | — | `genetics` |
| `products` | — | `needs` |
| `skins` | — | `cosmetics` |
| `riding` | — | `cosmetics`, `taming`, `ownership`, `simulation` |
| `storage` | — | `ownership` |
| `rp-documents` | — | — |
| `rp-memory` | `memory` | — |
| `scars` | `scars` | `rp-memory` |
| `rp-interactions` | `rp` | `rp-memory` |
| `bags` | — | `rp-interactions` |
| `professions`, `workers` | The section with the same name | `rp-interactions` |

With genetics off, pregnancies do not increase hunger and fertile eggs stay
protected without attempting to hatch. Re-enable genetics and reproduction
to resume. Castration requires management rights or the ownership bypass,
even when ownership is off.

Bridges require the matching plugin. Each file takes just `enabled`:
`bridge-craftengine`, `bridge-customcrops`, `bridge-marriagemaster`,
`bridge-miniplaceholders`, `bridge-placeholderapi`, `bridge-realisticseasons`,
`bridge-roseloot`, `bridge-worldguard`. MarriageMaster supplies family
groups to `ownership`.

With `needs` off, `feeding` still uses each species' diet for treats and
taming. The animal's saved hunger, thirst and weight stay unchanged.
With `feeding` off, grazing and crop eating leave world blocks untouched.

With `ownership` off, equipment changes, skin changes and passport transfers
are unavailable. Old access grants are cleared when the bond ends. With
`reproduction` off, existing fertile eggs remain protected from throwing
and dispensing.

`simulation` controls module simulation turns and catch-up. Behavior and
growth have separate switches. `storage` controls saddle storage. Saving
animals, binding their bodies and recovering existing cargo on death remain
active even when all optional mechanics are off. Keep the original data
and re-enable a mechanic to use its saved state again.
