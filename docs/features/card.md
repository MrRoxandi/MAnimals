# Animal card and nameplate

An animal shows what it needs without a command: a card opens on a click, and a nameplate rises above a nearby
animal. Both are built from the tabs the modules register, and both are text from
[`lang/`](../configuration/localization.md), so they follow the language of the player.

## The card

Shift+right-click an animal with an empty hand to open its card. The card is a zMenu inventory with one button per
tab; every tab shows its lines in the lore of its button.

Only a click with an empty hand counts. A click with an item in the hand belongs to
[feeding](feeding.md) and to the interaction of the animal, so food never opens the card and the card never eats the
food.

The state tab shows the needs of the animal, its weight, its health and its mood. A need that the species does not
track is shown as `gui.card.none`.

### Permissions

Every tab has a permission. The state tab is `manimals.card.state`, which everybody has until the server takes it
away. A player without the permission of a tab does not see its button.

### Turning it off

`card.gui: false` in [config.yml](../configuration/config.md) keeps the card from opening; the rest of the plugin
works as before.

## The nameplate

A player who sneaks within `card.tag_radius` blocks of an animal sees its name, an icon of its mood and a bar of its
hunger above it. The plate disappears when the player stands up or walks away. `/ma debug tag` replaces it on the
animal it is on.

The nameplate uses the fallback language: one text floats above the animal for every player who sees it.

### Turning it off

`card.tags: false` turns the nameplate off for the whole server.

## For an addon

A module registers its tabs in `onLoad` through `Registries.guiTabs`. A tab is a `GuiTab`: a slot, an optional
permission, an item, the lang key of its title, the lang keys of its lines and the values those lines show for an
animal. The adapter builds the inventory out of the tabs, so a module never touches zMenu.
