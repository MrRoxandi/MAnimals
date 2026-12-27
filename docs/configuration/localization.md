# Localization and placeholders

## Language files

The text that players see lives in `plugins/MAnimals/lang/<locale>.yml`, in the
[MiniMessage](https://docs.advntr.dev/minimessage/format.html) format. The name of the file is the locale: `en.yml` is
English, `ru.yml` is Russian, `ru_ru.yml` would be used before `ru.yml` for a Russian client. The plugin ships
`en.yml` and `ru.yml`; a file with the same name on the server replaces the built-in one.

The language of a player is the language of the client: `ru_ru` first, then `ru`, then `en`. A key that no language has
is shown as it is, and the console names it once, so a missing translation is easy to find. Every built-in language
has the same keys.

After an upgrade run `/ma validate`. Compare each reported replacement against the
matching `content/lang/<locale>.yml` in the jar and merge missing keys manually.
Validation leaves edited files untouched. See [upgrade and rollback](../administration/upgrade.md).

```yaml
command:
  reload:
    done: "<green>content revision {revision} published"
  denied: "MAnimals: you need {permission}"
```

`{name}` is filled by the command. `/ma` and the `message`, `actionbar` and `emote` mechanics read these keys; a text
that is not a key is shown as written, so old configs keep working. `/ma reload` applies changed language files.

### Extracting literals

Run `/ma lang extract` to move single-line names in your species, templates, breeds, variants and skins into
`lang/en.yml`. For example, `name: 'Farm cow'` in `species/cow.yml` becomes `name: 'species.cow.name'`.
Translate the same key in `lang/ru.yml` or another locale. If the English file is missing, extraction starts
from the bundled English messages so existing commands still work.

Extraction also handles `message` and `actionbar` text (including `message{text=Hello} @players`) and
long-form `emote` icons in behaviors. Use the long form for complex or quoted arguments. Known keys and
template substitutions stay in place. A conflicting English key stops extraction. Edited files are
[backed up](config.md); check the changes with `/ma validate` and apply them with `/ma reload`.

## Placeholders

Both placeholder plugins show the same four values, because both ask the same service of the core:

| PlaceholderAPI | MiniPlaceholders | Value |
| --- | --- | --- |
| `%manimals_count%` | `<manimals_count>` | How many animals MAnimals has loaded now. |
| `%manimals_mount_speed%` | `<manimals_mount_speed>` | The speed of the animal the player rides, in blocks per second, one decimal. |
| `%manimals_mount_mood%` | `<manimals_mount_mood>` | The leading emotion of the animal the player rides, such as `calm` or `fear`. |
| `%manimals_mount_stamina%` | `<manimals_mount_stamina>` | Remaining stamina as a whole percentage (0–100), empty without a managed mount or riding service. |

The `mount_` values are empty while the player rides nothing. Each plugin is optional: without it, its placeholders do
not exist and MAnimals works as usual.

## Conditions with other plugins

With PlaceholderAPI installed, a behavior condition can read a placeholder of any expansion through `papi()`:

```yaml
              idle:
                transitions:
                  - when: papi('%player_level%') > 30 -> alert
```

The placeholder is read for the player who rides the animal; without a rider the text stays as it is. Without
PlaceholderAPI the rule with `papi()` is switched off with the warning `MA-CFG-030`, and the other rules of the
behavior keep working. The placeholder is read away from the server thread, during the decision of the animal, so an
expansion that touches the world may need care.
