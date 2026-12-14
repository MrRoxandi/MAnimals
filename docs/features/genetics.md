# Genetics and traits

Every animal carries genes from its species and, once breeding is available, from its parents. Genes decide the
model size, the quality of its products and some of its abilities; traits are small extras a newborn may get; the
character of an animal is inherited too.

## Genes

A species declares its genes under `genes`. A numeric gene has bounds and may mutate; an allele gene has a few named
alleles and a dominance order.

```yaml
genes:
  size:   { min: 0.85, max: 1.15, mutation: 0.03 }
  yield:  { min: 0.5, max: 1.5, mutation: 0.05, sd: 0.15 }
  color:  { alleles: [W, B, s], dominance: W > B > s }
```

- A wild animal, one that has no parents, rolls each numeric gene evenly inside its bounds.
- A breed may set the mean of a gene, `genes: { yield: { mean: 1.2 } }`. If the gene also sets `sd`, the wild roll
  follows a normal distribution around that mean and is kept inside the bounds; without `sd` the roll stays even.
- Two parents pass a numeric gene as the mean of their values plus a mutation that is evenly spread in
  `±mutation`; the child value stays inside the bounds. Durations stay whole numbers of ticks.
- An allele gene takes one random allele from each parent. The phenotype is the allele that stands first in the
  `dominance` order, so a recessive phenotype appears only when both alleles are recessive.

The gene `size` scales the model on top of the `scale` of the animal's stage, from 0.85 to 1.15 times. `/ma inspect`
shows every gene, the alleles as `W/s`, and the traits of the animal.

## Traits

A species may list traits and the chance of each at birth:

```yaml
traits:
  fast:   { chance: 0.05 }
  frost:  { chance: 0.02, active: false }
```

- A newborn gets a trait with its `chance`.
- A trait that one of the parents has is `inherit_mult` times as likely, but never more likely than `max_chance`.
- Both numbers are settings of `config.yml`:

```yaml
traits:
  inherit_mult: 5
  max_chance: 1
```

`active`, `cost` and `cooldown` are accepted in the file and reserved for a later version; they do not change the animal yet. A behavior
may ask for a trait with `trait('fast')`, which is 1 when the animal has it and 0 otherwise.

## Character

A newborn keeps its character from both sides: each axis is the mean of the parents times `personality.inheritance`,
plus a roll around the mean of the species for the rest. The roll uses `personality.spread`, and the result stays
between 0 and 1.

```yaml
personality:
  inheritance: 0.5
  spread: 0.15
```

A wild animal rolls every axis around the mean of its species, as described in
[Species and breeds](../configuration/species.md#character).

## Pedigree and inbreeding

The parents of every bred animal are stored in the `pedigree` table of the database (`db` in
[`config.yml`](../configuration/config.md)) together with its species, breed and the game tick of birth. Every birth
adds a `BIRTH` entry to the journal of the newborn and an `OFFSPRING` entry to the journal of each parent; modules
and addons add further entries through the `Pedigree` service. The tables and the database file live beside the
plugin; see [Configuration](../configuration/config.md#configyml).

Wright's coefficient of inbreeding `F` is computed from the stored pedigree over `genetics.inbreeding_depth`
generations (default 5): full siblings give a child `F = 0.25`, half siblings `0.125`, a parent and its child
`0.25`; unrelated or unknown parents give `0`. Breeding and illness use it as the fertility and immunity penalties
of their own settings.

## What is not here yet

The breeding itself, the pregnancy or the egg that plays these rules, comes with the reproduction module. This page
describes the genes themselves; a bred animal will get the genes, traits and character of its parents as described
here.

## Settings

| Key in `config.yml` | Default | Meaning |
| --- | --- | --- |
| `traits.inherit_mult` | 5 | How much more likely a parent's trait is. |
| `traits.max_chance` | 1 | The highest chance of a trait after the multiplier. |
| `personality.inheritance` | 0.5 | The share of the parents in a character axis of a child. |
| `personality.spread` | 0.15 | The spread of a wild roll around the mean of the species. |
