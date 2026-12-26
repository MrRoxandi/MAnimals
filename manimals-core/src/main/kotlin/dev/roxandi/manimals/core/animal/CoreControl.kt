package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.CALM
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PetCommandFailure
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.core.products.ProductDelivery
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player

private const val FULL_SATISFACTION = 100.0

/**
 * What a module may do to a live animal. The needs and the weight belong to the data of the animal, so they are saved
 * with it; a behavior event goes to its next decision; damage goes to the body on the thread of the animal.
 */
@Suppress("TooManyFunctions")
internal class CoreControl(
    private val animals: AnimalBinder,
    private val behaviors: Behaviors,
    private val moodOf: (Animal) -> String = { CALM },
    private val delivery: ProductDelivery? = null,
    private val station: (Location) -> NamespacedId? = { null },
    private val needsEnabled: Boolean = true,
) : AnimalControl {
    override fun body(animal: Animal) = animals.bodyOf(animal)

    override fun save(animal: Animal) {
        body(animal)?.let(animals::save)
    }

    override fun ridingPose(
        animal: Animal,
        animation: String?,
        pitch: Double,
        roll: Double,
    ) {
        animals.animatorOf(animal)?.ride(animation, pitch, roll)
    }

    override fun equipment(
        animal: Animal,
        effects: List<dev.roxandi.manimals.api.CosmeticEffects>,
    ) {
        animals.animatorOf(animal)?.equipment = effects
    }

    override fun setSkin(
        animal: Animal,
        skin: String?,
    ) = animals.setSkin(animal, skin)

    override fun tracker(animal: Animal) = animals.trackerOf(animal)

    override fun modelOf(animal: Animal) = animals.modelOf(animal)

    override fun stationAt(location: Location): NamespacedId? = station(location)

    override fun inState(
        animal: Animal,
        path: String,
    ): Boolean {
        val brain = animals.bodyOf(animal)?.let(behaviors::brain) ?: return false
        return brain.snapshot().regions[path.substringBefore('/')]?.any { it.path == path } == true
    }

    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = animals.individualOf(animal)?.read(codec)

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        val body = animals.bodyOf(animal) ?: return false
        animals.update(animal) { it.with(codec, value, body.persistentDataContainer.adapterContext) }
        return true
    }

    override fun needs(animal: Animal): Map<NamespacedId, Double> = animals.needsOf(animal)

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) {
        if (!needsEnabled) return
        val kept = values.mapValues { it.value.coerceIn(0.0, FULL_SATISFACTION) }
        animals.update(animal) { it.copy(needs = it.needs + kept) }
    }

    override fun weight(animal: Animal): Double = animals.weightOf(animal)

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) {
        if (!needsEnabled) return
        val kept = value.coerceIn(0.0, 1.0)
        animals.update(animal) { it.copy(weight = kept) }
    }

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        animals.emit(animal, BehaviorEvent(event, args))
    }

    private fun commandBrain(animal: Animal) =
        body(animal)
            ?.takeIf { it.isValid && !it.isDead }
            ?.let(behaviors::brain)
            ?.takeIf { it.awake && it.animal.id == animal.id }
            ?.takeIf { it.animal.species == animal.species && it.animal.stage == animal.stage }

    override fun handlesPetCommand(
        animal: Animal,
        name: String,
    ): Boolean = commandBrain(animal)?.handlesCommand(name) == true

    override fun enqueuePetCommand(
        animal: Animal,
        name: String,
        valid: () -> Boolean,
    ): PetCommandResult =
        commandBrain(animal)?.enqueueCommand(name, valid) ?: PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) {
        val body = animals.bodyOf(animal) ?: return
        if (amount <= 0 || body.isDead) return
        // The death event is called inside damage(): the cause must be on the animal before that (R-HLTH-04).
        val lethal = body.health <= amount
        if (lethal) animals.update(animal) { it.copy(deathCause = cause) }
        body.damage(amount)
        if (lethal && !body.isDead) animals.update(animal) { it.copy(deathCause = null) }
    }

    override fun health(animal: Animal): Double {
        val body = animals.bodyOf(animal) ?: return 1.0
        val max = body.getAttribute(Attribute.MAX_HEALTH)?.value ?: body.health
        return if (max <= 0) 1.0 else (body.health / max).coerceIn(0.0, 1.0)
    }

    override fun mood(animal: Animal): String = moodOf(animal)

    override fun farm(animal: Animal): String = delivery?.farm(animal).orEmpty()

    override fun produce(
        animal: Animal,
        product: ProductSpec,
        data: Map<String, String>,
        player: Player?,
    ) {
        delivery?.produce(animal, product, data, player)
    }
}
