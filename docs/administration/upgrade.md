# Upgrade from 0.2.0 and roll back safely

These steps cover a 0.3.0 source build. Keep the published jar you currently run.
Test the upgrade on an isolated copy with compatible Paper, Java 25 and matching addons.
Use a separate copy of the database. Never point a test server at production storage.

## Take one consistent backup

1. Stop the server cleanly. Save its plugin jars, addon versions, resource packs and external
   model or item configurations. Back up **all worlds**, including entity and world data,
   player inventories and containers holding stored-animal items.
2. Save the entire `plugins/MAnimals/` directory, including `config.yml`, `modules/`, `packs/`,
   `packs/.disabled/`, `data/game-time`, `owner-index-pending/` and `companion-deaths-pending/`
   when present. Keep the pending files private: they can contain owner IDs and animal snapshots.
3. Back up the database at the same stop. Copy the closed SQLite database and any sidecars,
   including an external `db.file`, or take a consistent server database backup.
   Record the database target and the resolved absolute SQLite path. Both journals are bound
   to that target. Changing the SQLite location can invalidate pending recovery even for an
   identical copy. Resolve pending changes on the original target before relocating or
   cloning it. Never discard either pending directory to bypass a warning.

First startup can apply additive database migrations. Saving an older version 9 individual
writes version 10 with the `legacy` profile. The original animal UUID, ownership and stored
data remain attached. Installing a named profile does not convert an existing animal.
The `.backup/` folder contains earlier YAML files only. It cannot roll back world or database data.

## Recover a failed companion death

If the log reports an unconfirmed death, keep the animal's `<uuid>.pending` file in
`companion-deaths-pending/`. The pet keeps its active slot and the affected collection
can report unavailable. Back up the stopped server, restore database access and disk
permissions, then restart with the original database settings. Startup automatically
retries the death, including its original recovery deadline and snapshot or permanent
owner removal. Check the log and `/animals pets` before admitting players.

A different database, damaged file or conflicting revision, body or owner requires
investigation. Preserve both journals and the matching database and worlds. Compare
the logged UUID with the last consistent backup before restoring anything. If both
the local journal and SQL write failed, automatic recovery may be impossible.

## Keep local edits

Open the new jar as an archive **outside the live plugin folder**. Compare its `content/`
tree with the same relative paths under `plugins/MAnimals/`. For example, server
`lang/en.yml` replaces `content/lang/en.yml` as a whole. A server file does not inherit
new keys from the bundled file it replaces. Preserve comments, custom values and translations.
Validation leaves the files untouched. A successful startup or reload can add `config-version`
to an unversioned file, saving the original in `.backup/`. It does not merge missing translations.

- Run `/ma validate` and check the replacement lines. For each `lang/en.yml` and `lang/ru.yml`
  replacement, compare the corresponding `content/lang/` file. Merge missing entries such as
  `pets.empty`, `command.population.NO_WORLD` and `command.spawn.profile`, keeping the placeholders intact.
  Include `[--profile id]` in `command.usage` and `command.spawn.usage`.
  Review the `collection` messages for the new menu in both languages.
  Update custom help text as needed. A key missing from every selected language is shown literally.
- Compare `species/cat.yml`, `behaviors/house_cat.yml`, `behaviors/pet.yml` and inherited
  templates. Merge the command interrupts and their destination states together. For example,
  a home handler needs its `go_home` state and failure transitions. Review console actions
  before enabling a pack. Move obsolete replacements outside the content tree to use the
  bundled version after backup.
- To opt into [petting and play](../features/pet-commands.md), merge `pet: 10` and `play: 10`
  into `policies.command-trust` in the companion profile. Keep the existing thresholds.
  In `behaviors/house_cat.yml`, include the `command{name=pet} -> ^purr` and
  `command{name=play} -> ^play` interrupts and their states. A missing threshold leaves
  that order out of the profile's list. A missing handler appears under `unhandled` once
  the order is enabled. These commands work with RP gestures off.
- Compare `profiles/companion.yml` and the [optional profile examples](../configuration/profiles.md).
  Copy only the presets you want. Review existing `modules/*.yaml` switches and overrides,
  especially optional RP modules. A [population file](../configuration/populations.md)
  enables automatic admission; set the world, anchors and limits before installation.
- The four optional pigeon models are in [docs/models](../models/). Install them in BetterModel
  and [distribute the combined client pack](../features/models.md#client-pack). The plugin jar
  alone does not deliver those textures. Native cats can run without BetterModel.

## Verify and deploy

Run `/ma doctor`, `/ma validate --profile companion` and `/ma preview cat`. Check the reported
source locations, missing handlers, provider registrations, model assets and pending changes.
Correct errors, then `/ma reload` for content or restart for switches and database settings.
Failed content compilation preserves the previous live revision. Verify `/animals`, `/animals pets`
and `/ma explain <uuid>` against a known animal. Check optional areas with `/ma population preview <area>`.
Repeat the backup and upgrade on production only after the isolated test succeeds.

## Roll back

Stop the server. Preserve the failed state separately for diagnosis. Restore the old jars,
all worlds and player data, the full plugin directory **including both matching journals**,
the original database at the original target and path, and the matching external assets
from the same backup. Restart and check the logs, owner list and a known animal.
Replacing only the jar risks mixing newer individual data, storage tokens and SQL records
with older code. Changes since the backup will be lost on restore.
