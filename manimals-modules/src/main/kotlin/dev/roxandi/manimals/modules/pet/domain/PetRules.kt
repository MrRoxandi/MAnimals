@file:Suppress("MagicNumber")

package dev.roxandi.manimals.modules.pet.domain

import dev.roxandi.manimals.api.PetCommands

/** The trust an animal needs for each command (R-TAME-06): 20 to follow, stay and sit, 50 for home and guard. */
internal data class PetRules(
    val thresholds: Map<String, Double> =
        mapOf(
            PetCommands.FOLLOW to 20.0,
            PetCommands.STAY to 20.0,
            PetCommands.SIT to 20.0,
            PetCommands.HOME to 50.0,
            PetCommands.GUARD to 50.0,
        ),
)

/** Global commands in configuration order, followed by any profile-only commands. */
internal fun available(
    rules: PetRules,
    trust: Double,
): Set<String> = rules.thresholds.keys.filterTo(linkedSetOf()) { allowed(rules, it, trust) }

/** Whether [name] is a command and [trust] reaches its threshold. */
internal fun allowed(
    rules: PetRules,
    name: String,
    trust: Double,
): Boolean = rules.thresholds[name]?.let { trust >= it } ?: false
