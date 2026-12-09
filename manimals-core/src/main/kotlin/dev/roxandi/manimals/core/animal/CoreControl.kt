package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.engine.behavior.BehaviorEvent

private const val FULL_SATISFACTION = 100.0

/**
 * What a module may do to a live animal. The needs and the weight belong to the data of the animal, so they are saved
 * with it; a behavior event goes to its next decision; damage goes to the body on the thread of the animal.
 */
internal class CoreControl(
    private val animals: AnimalBinder,
    private val behaviors: Behaviors,
    private val log: (String) -> Unit,
) : AnimalControl {
    override fun needs(animal: Animal): Map<NamespacedId, Double> = animals.needsOf(animal)

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) {
        val kept = values.mapValues { it.value.coerceIn(0.0, FULL_SATISFACTION) }
        animals.update(animal) { it.copy(needs = it.needs + kept) }
    }

    override fun weight(animal: Animal): Double = animals.weightOf(animal)

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) {
        val kept = value.coerceIn(0.0, 1.0)
        animals.update(animal) { it.copy(weight = kept) }
    }

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        val body = animals.bodyOf(animal) ?: return
        behaviors.raise(body, BehaviorEvent(event, args))
    }

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) {
        val body = animals.bodyOf(animal) ?: return
        if (amount <= 0 || body.isDead) return
        val lethal = body.health <= amount
        body.damage(amount)
        // TODO(Q-162): the cause of a death is kept with P2-06; until then it is only written to the log (R-HLTH-04).
        if (lethal) log("MAnimals: ${animal.species} ${animal.id} died of $cause")
    }
}
