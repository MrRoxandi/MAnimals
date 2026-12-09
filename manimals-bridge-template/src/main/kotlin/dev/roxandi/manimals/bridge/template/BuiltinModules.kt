package dev.roxandi.manimals.bridge.template

import dev.roxandi.manimals.api.AnimalModule

/** The modules of this bridge; the plugin adds them in its own `BuiltinModules`. */
public fun builtinModules(): List<AnimalModule> = listOf(TemplateBridge())
