# Content packs

Place a folder `sky/` or a ZIP `sky.zip` in `plugins/MAnimals/packs/`. Put `pack.yml` at its root,
not inside another folder. Run `/ma validate` first, then `/ma reload` and `/ma pack list`.
Validation does not install assets. Use only packs you trust to supply model files and CraftEngine configs.

## A first pack

`packs/sky/pack.yml`:

```yaml
id: sky
version: 1.2.0
strict: true
authors: [Ada]
priority: 10
requires:
  manimals: ">=0.1"
```

`packs/sky/species/pony.yml`:

```yaml
body: { type: HORSE, movement: ground }
name: Sky pony
```

Run `/ma spawn sky:pony`. A server `species/pony.yml` still defines a separate `manimals:pony`.
`id` and `version` are required in the manifest. The ID must match the folder or ZIP stem and use
lowercase letters, digits, `_`, `-` or `.`. `manimals` and `.disabled` are reserved. Do not install
two copies of the same pack.

Use `strict: true` for new packs. A `requires.manimals` minimum of `0.3.0` or newer
also enables strict checking automatically, including exact versions. Reserved behavior
words in a compiled pack source or patch then prevent publication. Older packs without
that requirement or opt-in and server files get a warning with the source position.
The pack's own `version` is independent. Check `/ma docs export` before using a word.

Packs use the usual `templates/`, `species/`, `breeds/`, `variants/`, `animations/`, `behaviors/`,
`cosmetics/`, `tags/`, `lang/`, `profiles/`, `populations/` and `curves.yml` layout. IDs are prefixed with the pack ID. Inside a
file, an explicit `id` can be local or qualified. Templates, animation profiles and [curves](curves.md)
look up local names first, then global names. Use qualified references for pack-specific tags and
language keys, e.g. `'#sky:grain'` and `sky:pony.name`. Expressions use the same allowlist as server files.

## Dependencies and assets

Optional manifest sections (replace `requires` above):

```yaml
requires:
  manimals: ">=0.1"
  bettermodel: "*"
  craftengine: "*"
  packs: { fantasy_base: ">=1.0" }
assets:
  bettermodel: models/
  craftengine: items/
```

Use `*` for any installed version, an exact version, or a numeric comparison (`>=`, `>`, `<=`, `<`, `=`).
Plugin names are case-insensitive. Missing, disabled, incompatible or cyclic dependencies skip the
affected packs with `MA-CFG-040`. Check `/ma pack info sky` for the reason.

With BetterModel enabled, MAnimals copies `.bbmodel` files to `plugins/BetterModel/models/sky/`
after successful compilation. Without it, MAnimals leaves that directory untouched. Omit
`requires.bettermodel` if the pack also offers vanilla content that should remain available.
CraftEngine `.yml` files go to `plugins/CraftEngine/resources/sky/configuration/`, keeping their subfolders.
Existing files are preserved. Review and remove obsolete copies yourself before upgrading assets;
reload the corresponding plugin and regenerate its resource pack as needed.

Use unique lowercase `.bbmodel` basenames across packs and the BetterModel models folder.
Two files named `wing.bbmodel` collide even under different folders or namespaces. Validation
also rejects distinct qualified model references with the same basename. Use the same ID
wherever you intentionally share an asset. After installing assets, set the
[client pack UUID](../features/models.md#client-pack) and send that pack to players.

ZIPs are read without unpacking them onto disk. Across all packs a load allows 4,096 entries, up to
16 MiB per file and 64 MiB uncompressed total. Use relative `/` paths up to 512 characters with
letters, digits, dots, underscores and hyphens. Links, traversal segments and device names are rejected.

## Patches and disabling

To adjust a built-in species, put `name: Barn cat` in
`packs/sky/patches/manimals/species/cat.yml`. To patch a different pack, replace `manimals` with
its ID. Patches merge directly after the targeted file, so a template patch reaches its descendants.
Use normal merge operators such as `tags+` or `weight: "*1.5"`. A patch cannot set `id`, `extends`
or `abstract`. Higher `priority` wins (default `0`); ties apply in ascending pack ID order.
Missing targets and server-owned files, including replacements of built-ins, are skipped with `MA-CFG-041`.

`/ma pack disable sky` freezes its animals in place, preserving their data. `/ma pack enable sky`
restores them when their species are available again. Switches persist through restarts using empty
markers under `packs/.disabled/`. A failed reload keeps the previous content and switch state.
Disabling a pack does not delete assets from other plugins.
