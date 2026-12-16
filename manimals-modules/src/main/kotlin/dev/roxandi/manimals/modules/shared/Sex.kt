package dev.roxandi.manimals.modules.shared

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.engine.random.SeededRandom

internal fun Animal.female(): Boolean = SeededRandom(id.leastSignificantBits).nextInt(2) == 0
