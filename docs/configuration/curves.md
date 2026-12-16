# Curves

A curve turns one number into another. Expressions read it with `curve(name, x)`, for example
`curve(lay_by_hunger, need(hunger))`.

Curves are declared in `plugins/MAnimals/curves.yml`: a name and a list of `[x, y]` points.

```yaml
lay_by_hunger:
  - [0.0, 1.0]
  - [0.5, 0.8]
  - [1.0, 0.0]
```

Between two points the value changes linearly. Before the first point the curve keeps the value of the first
point, after the last point the value of the last one. With the file above:

| x | `curve(lay_by_hunger, x)` |
| --- | --- |
| -1 | 1.0 |
| 0.25 | 0.9 |
| 0.5 | 0.8 |
| 0.75 | 0.4 |
| 2 | 0.0 |

## Rules

- A name consists of `a-z`, `0-9` and `_` and does not start with a digit.
- A curve has at least two points; a point is exactly two numbers.
- `x` grows from point to point. Points are not sorted for you, and the same `x` cannot appear twice.
- A name is declared once in a file.
- When several content sources declare the same curve, the later one replaces it as a whole. Points are never
  mixed, and merge operators such as `name+` are not supported. Curves of other names are kept.
- Parameters and constants (`${name}`) are not replaced in `curves.yml`.

Any broken curve is an error with the file, line and column: `/ma validate` shows it, and `/ma reload` keeps the
previous content. An expression that names a curve that does not exist is an error when it is compiled.

In a [content pack](packs.md), `curves.yml` declares names in that pack's namespace. A formula written
in a `sky` file looks up `curve(bite, x)` as `sky:bite` first, then `bite`. A shared template keeps
the lookup rules of the file that contains the expression.

Example file: [`docs/examples/curves.yml`](../examples/curves.yml).
