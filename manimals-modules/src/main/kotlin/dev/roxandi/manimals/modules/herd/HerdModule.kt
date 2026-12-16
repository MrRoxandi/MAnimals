package dev.roxandi.manimals.modules.herd

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Herd
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.shared.female

internal class HerdModule :
    AnimalModule,
    Herd {
    override val id = NamespacedId.of("herd")

    override fun leader(adults: Collection<Animal>): Animal? =
        adults
            .filter { it.stage == "adult" || it.stage == null }
            .maxWithOrNull(compareBy<Animal> { bravery(it) }.thenBy { it.livedTicks }.thenBy { it.id })

    override fun defends(
        animal: Animal,
        threshold: Double,
    ): Boolean = !animal.female() && bravery(animal) > threshold

    private fun bravery(animal: Animal) = animal.personality["bravery"] ?: 0.0
}
