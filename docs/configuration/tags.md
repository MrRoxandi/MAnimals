# Item and entity tags, and the item providers

A tag is a named list of things that content files can use instead of repeating them: a ration for `diet:`, a group
of items for a condition, a group of entity types for a search. Tags live in `plugins/MAnimals/tags/`:

```text
tags/items.yml      # item tags: grain, seeds, meat, fish, nectar, your own
tags/diet.yml       # rations: what a species eats, built from the item tags
tags/entities.yml   # entity tags: predator, livestock, your own
```

## Item tags

```yaml
# tags/items.yml
grain:
  - minecraft:wheat
  - minecraft:hay_block
  - "#farm_grain"          # another tag of this file
farm_grain:
  - craftengine:farm:rice  # an item of another plugin, see the bridge below
```

An entry is `provider:id`: the provider is `minecraft` or the plugin whose bridge is installed. `#name` is another
tag of the same file. The tags are expanded once at load, so a mistyped item, a tag that contains itself or a
provider whose plugin is not installed is reported in the console with the file, line and column instead of failing
later. An entry of a plugin that is not installed is skipped with a warning, and the rest of the tag still works.

## Rations

A ration is what a species may eat. It is built from the item tags and can add items of its own:

```yaml
# tags/diet.yml
grain:
  - grain                  # the item tag `grain` of tags/items.yml
  - craftengine:farm:oats  # an item of CraftEngine
herbivore:
  - "#grain"               # another ration of this file
  - seeds
```

The built-in file has `grain`, `seeds`, `meat`, `fish`, `nectar`, `herbivore` and `carnivore`.

A `holding(#tag)` condition of a behavior reads the item tags: it is true when a player within
[`behavior.max_radius`](config.md) holds an item of the tag in either hand. Unlike `near`, it does not take a
radius of its own.

```yaml
- follow: 0.6 ?holding(#grain)
- follow: 0.6 ?holding(minecraft:apple)
```

The reference of an item is written with its provider; a bare name is taken as a `minecraft:` item.

## Entity tags

```yaml
# tags/entities.yml
predator:
  - minecraft:wolf
  - minecraft:fox
  - "#hostile_cat"
hostile_cat:
  - minecraft:ocelot
```

`near(#predator, 16)` and `sense{tag=predator, r=16}` use these tags. A type is written with or without
`minecraft:`. The tags of the file are added to `behavior.vanilla_tags` of `config.yml`, so both ways of naming a
group work.

## CraftEngine

The bridge `manimals-bridge-craftengine` gives the content the items, blocks and furniture of
[CraftEngine](https://modrinth.com/plugin/craftengine). The bridge is on when CraftEngine is installed:

- ids are written `craftengine:<id>`, for example `craftengine:farm:egg`;
- an item is created from the item configuration of CraftEngine, and an item in hand is recognised as the same item,
  so tools and food of a content pack work in `holding(...)` and in tags;
- a placed block or furniture is recognised by its CraftEngine id, which stations will use.

To switch the bridge off, set `enabled: false` in `modules/bridge-craftengine.yaml` and restart.

Without CraftEngine, or with the bridge off, an id of the form `craftengine:...` is reported as an entry of a plugin
that is not installed and is skipped; the rest of the content loads as usual.

## Adding another plugin

A bridge is a small Gradle module: copy `manimals-bridge-template`, add the `compileOnly` dependency on the API of
the plugin, implement an `ItemProvider` and register it in `onLoad`. The API of the other plugin is compiled against
but never packed into the jar of MAnimals, so a server without the plugin runs the same jar.
