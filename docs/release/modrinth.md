# Modrinth project setup

What to prepare once, before the first release is published. The text of the page is `MODRINTH.md` in the root of
the repository; paste it into the description of the project.

## The page

- **Title and summary:** `MAnimals`, "Living animals for Paper: needs, products and behaviour in YAML".
- **Categories:** Game mechanics, Management, Utility. The environment is server-side.
- **License:** `LGPL-3.0-or-later`, with a link to the license text.
- **Links:** the repository is private, so leave source and issues empty until it is public, then add them.
- **Icon:** `assets/manimals-logo.webp`, a 1024 x 1024 image; Modrinth shrinks it.
- **Gallery:** upload `assets/manimals-banner.webp` as the featured image and add screenshots of the animal card,
  a farm, a nest with an egg and the nameplate. The images of the description are uploaded to the gallery or to the
  Modrinth CDN, because a private repository gives no public image links.

## Dependencies on the version page

Required: BetterModel and zMenu. Optional: CraftEngine, RoseLoot, PlaceholderAPI and MiniPlaceholders.

## Publishing

`release.yml` publishes a version to Modrinth on a `v*` tag once the repository variable `MODRINTH_PROJECT_ID` and
the secret `MODRINTH_TOKEN` (scope: create versions) are set. Create the project first, as a draft, and copy its id.
