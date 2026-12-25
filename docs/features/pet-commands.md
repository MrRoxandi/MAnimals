# Commands to a tame animal

`/animals command <animal>` lists what the animal obeys; `/animals command <animal> <name>` gives a command.
Managers can target a loaded animal by UUID. The
animal obeys a command when its trust in the owner reaches the threshold of the command:

| Command | Default trust | What the animal does |
|---------|---------------|----------------------|
| `follow` | 20 | follows its owner |
| `stay` | 20 | stands still |
| `sit` | 20 | sits |
| `home` | 50 | walks to its home station |
| `guard` | 50 | stands guard |

```yaml
pet:
  commands:
    guard: 70   # trust from 0 to 100; a wrong value keeps the default
```

Only a player who may `manage` the animal gives commands. The behavior template `pet` (part of `ungulate`) receives
them as `command{name}` and reacts to `owner_join` (the owner came online) with excitement; `owner_leave` is sent when
the owner goes away. Behavior files may use `trust`, `owner_online`, `owner_near(r)` and the targeter `@owner`.
