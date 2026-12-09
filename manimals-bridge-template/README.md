# `manimals-bridge-template`

The skeleton of a bridge: a module that registers an item provider for another plugin. Copy the folder, then:

1. Rename the module in `settings.gradle.kts` and in the `build.gradle.kts` of this folder.
2. Rename the package and the module id `manimals:bridge/template`.
3. Add `compileOnly` (and `testImplementation`) for the API of the plugin in `build.gradle.kts`, and its
   `softdepend` in `paper-plugin.yml` of `manimals-plugin`.
4. Replace the sample item provider with the items, blocks or other things of the plugin.
5. Add the module to `builtinModules` of `manimals-plugin`, behind a check that the plugin is installed.
6. Keep the tests: `ItemProviderContract` proves that the provider creates its item and names it back.

The API of the other plugin must not reach the jar of MAnimals: it is `compileOnly`, and the bridge is the only
module that sees it.
