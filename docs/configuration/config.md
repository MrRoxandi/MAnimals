# config.yml

`plugins/MAnimals/config.yml` is optional. `/ma reload` applies it.

```yaml
storage:
  flush: 30s    # how often loaded animals are saved
animation:
  walk_speed: 0.2                     # blocks per second
  run_speed: 3.0
  idle_variants: { every: 8s..20s }
  anim_timeout: 3s
behavior:
  period: 5t            # how often an animal decides
  force_priority: 100
  max_radius: 64        # blocks
  herd_radius: 16
  hearing_radius: 32
  threat_memory: 10s
  low_health: 0.25
  block_radius: 8       # at most 16
  wander_radius: 8
  flee_radius: 16
  follow_distance: 3
  jump_power: 0.5
  leap_power: 0.8
  carrier_speed: 0.15   # blocks per tick
```

| Key | Meaning |
| --- | --- |
| `storage.flush` | A duration such as `30s` or `5m`, longer than 0. Default `30s`. Animals are also saved when their chunk unloads and when the server stops. |
| `animation.walk_speed` | A body faster than this, in blocks per second, walks. Default `0.2`. |
| `animation.run_speed` | A body faster than this runs. Default `3.0`. |
| `animation.idle_variants.every` | A range such as `8s..20s`: the pause between the [idle variants](../features/models.md#animations) of a standing animal. Default `8s..20s`. |
| `animation.anim_timeout` | The longest a change of state waits for an animation of the model. Default `3s`. |
| `behavior.period` | How often an animal with a [behavior](../features/behavior.md) decides, at least `1t`. Default `5t`. |
| `behavior.force_priority` | An interrupt of this priority or more leaves a state before its `min_time`. Default `100`. |
| `behavior.max_radius` | No search of a condition, event, targeter or goal reaches further. Default `64`. |
| `behavior.herd_radius` | The radius of `@herd` without `r`. Default `16`. |
| `behavior.hearing_radius` | How far thunder is heard. Default `32`. |
| `behavior.threat_memory` | How long an animal remembers who hurt it. Default `10s`. |
| `behavior.low_health` | The share of health below which `low_health` happens. Default `0.25`. |
| `behavior.block_radius` | How far `@block` and `graze` look. Default `8`, at most `16`. |
| `behavior.wander_radius`, `behavior.flee_radius` | `r` of `wander` and `flee` when it is not written. Defaults `8` and `16`. |
| `behavior.follow_distance` | `distance` of `follow` when it is not written. Default `3`. |
| `behavior.jump_power`, `behavior.leap_power` | `power` of `jump` and `leap` when it is not written. Defaults `0.5` and `0.8`. |
| `behavior.carrier_speed` | How fast a carrier moves at speed 1, in blocks per tick. Default `0.15`. |
