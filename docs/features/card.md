# Animal card and nameplate

An animal shows what it needs without a command: a card opens on a click, and a nameplate rises above a nearby
animal. Both use text from
[`lang/`](../configuration/localization.md), so they follow the language of the player.

## The card

Shift+right-click an animal with an empty hand to open its card. The card shows the animal's needs, weight, health,
and mood. It also opens pages for genes and traits, a three-generation pedigree, and the most recent life
journal entries (newest first). Pedigree and journal data come from the configured database.

Hold a spyglass when opening the card, or have the `manimals.card.breeder` permission, to see exact gene values
and both alleles. Other players see a qualitative description and the expressed allele. The journal limits exact
diagnoses to `manimals.vet`. Food still goes to
[feeding](feeding.md).

State details require `manimals.card.state` (granted by default).

### Chat mode

To show the same card in chat, set these values in `config.yml` and run `/ma reload`:

```yaml
card:
  gui: false
  chat: true
```

Set both flags to `false` to disable it altogether.

### Menu files

Edit `plugins/MAnimals/menus/card/*.yml`, or add menus in nested directories under `menus/`.
`card/index.yml` is the entry point. Reload with `/ma reload`. Rows range from 1 to 6 and slots count from 0.
`section` selects the data (`state`, `genes`, `pedigree`, or `journal`); `data-slots` sets its display order,
and `data-item` sets the vanilla icon. A button can open another menu with `open:<path without .yml>`, switch
pages with `previous` or `next`, close the inventory with `close`, or serve as decoration with `none`.

```yaml
title: "<font:nexo:default>\uE001</font>"
rows: 1
buttons:
  4:
    item: BOOK
    title: "@gui.card.tab.genes"
    lore: ["<gray>Inspect the animal's genes</gray>"]
    action: "open:card/genes"
```

In titles and lore, `@key` resolves a key from `lang/en.yml` or the player's language, such as `lang/ru.yml`.
Literal strings also accept MiniMessage. For a Nexo or CraftEngine glyph, copy its font key and code point
from the server resource pack into a MiniMessage `<font:namespace:key>` tag. The example uses an illustrative
font and code point; players must have the pack applied to see the glyph.

## The nameplate

A player who sneaks within `card.tag_radius` blocks of an animal sees its name, an icon of its mood and a bar of its
hunger above it. The plate disappears when the player stands up or walks away. `/ma debug tag` replaces it on the
animal it is on.

The nameplate uses the fallback language: one text floats above the animal for every player who sees it.

### Turning it off

`card.tags: false` turns the nameplate off for the whole server.

## For an addon

A module registers `GuiTab`s in `onLoad` through `Registries.guiTabs`. A card's state section lists the tabs in
slot order and renders their localized lines only for players with the tab's permission.
