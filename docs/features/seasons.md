# Seasons

The season and the temperature of a world come from RealisticSeasons; MAnimals has no calendar of its own. With the
plugin installed, the content may use the condition `season`, the condition `temperature`, the behavior event
`season_change` and the `seasons:` multipliers of a need.

## What the content sees

| Word | Value |
| --- | --- |
| `season` | `spring`, `summer`, `autumn` or `winter`, the season of the world of the animal now. |
| `temperature` | The temperature where the animal stands, in degrees Celsius, as RealisticSeasons computes it from the season, the biome and the height. |
| `season_change{from, to}` | An event, raised when the season of the world turns; both arguments are the names above. |

```yaml
regions:
  activity:
    states:
      idle:
        transitions:
          - when: season = winter & temperature < 0 -> cold
          - on: season_change{to=spring} -> shedding
```

A need may fall faster or slower in a season; the multiplier is 1 for a season without an entry:

```yaml
needs:
  hunger: { decay: 4/h, seasons: { winter: 1.5, summer: 0.8 } }
```

## Without the plugin

Nothing of the above is there: `season`, `temperature` and `season_change` are reported as words that need the plugin,
the rules that use them are switched off, and `seasons:` of a need is ignored with the warning `MA-CFG-031`. A species
with either still loads, without the seasonal part.

MAnimals has no calendar, so a server without RealisticSeasons keeps a constant season: every multiplier of
`seasons:` is 1 and no `season_change` is ever raised.

To switch the bridge off on a server that has the plugin, add to `config.yml`:

```yaml
bridges:
  realisticseasons: false
```

## Shedding the coat

There is no `molt` mechanic yet: the content has the `season_change` event as its hook, so a behavior can react to the
new season with an animation and an item by hand. A coat that the engine grows and sheds on its own is not there.

## Cowardly details

The bridge calls the API of the plugin, which is closed source and does not publish a Maven artifact: the calls
`SeasonsAPI.getSeason(World)` and `SeasonsAPI.getAirTemperature(Location)` are made by name (checked against
RealisticSeasons 12.0.1). The plugin's `FALL` is `autumn` in the content, and a world where the plugin is disabled has
no season. A version of the plugin without these calls reports no season instead of failing a tick.
