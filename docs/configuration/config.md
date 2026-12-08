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
```

| Key | Meaning |
| --- | --- |
| `storage.flush` | A duration such as `30s` or `5m`, longer than 0. Default `30s`. Animals are also saved when their chunk unloads and when the server stops. |
| `animation.walk_speed` | A body faster than this, in blocks per second, walks. Default `0.2`. |
| `animation.run_speed` | A body faster than this runs. Default `3.0`. |
| `animation.idle_variants.every` | A range such as `8s..20s`: the pause between the [idle variants](../features/models.md#animations) of a standing animal. Default `8s..20s`. |
| `animation.anim_timeout` | The longest a change of state waits for an animation of the model. Used once behaviors drive the animals. Default `3s`. |
