package dev.roxandi.manimals.modules.pet.config

import dev.roxandi.manimals.api.PetCommands
import dev.roxandi.manimals.modules.pet.domain.PetRules
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

private const val MAX_TRUST = 100.0

/** `pet.commands.<name>` of `config.yml`: the trust a command needs; a wrong value keeps its default. */
internal fun petRules(
    root: MapNode?,
    warn: (String) -> Unit,
): PetRules {
    val defaults = PetRules().thresholds
    val section = (root?.get("pet") as? MapNode)?.get("commands") as? MapNode
    return PetRules(
        PetCommands.ALL.associateWith { name ->
            val node = section?.get(name)
            val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it in 0.0..MAX_TRUST }
            if (node != null && value == null) warn("MAnimals: pet.commands.$name is a number from 0 to 100")
            value ?: defaults.getValue(name)
        },
    )
}
