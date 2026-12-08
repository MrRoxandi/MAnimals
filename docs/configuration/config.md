# config.yml

`plugins/MAnimals/config.yml` is optional. `/ma reload` applies it.

```yaml
storage:
  flush: 30s    # how often loaded animals are saved
```

| Key | Meaning |
| --- | --- |
| `storage.flush` | A duration such as `30s` or `5m`, longer than 0. Default `30s`. Animals are also saved when their chunk unloads and when the server stops. |
