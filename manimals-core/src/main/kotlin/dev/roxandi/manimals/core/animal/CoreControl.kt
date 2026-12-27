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
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Steerable
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.InventoryHolder

private const val FULL_SATISFACTION = 100.0
private val COSMETIC_ARMOR = NamespacedKey("manimals", "cosmetic_armor")

internal fun Mob.carriesItems(): Boolean {
    // The saddle slot first appeared in 1.21.5. Older pigs and striders keep a separate saddle flag.
    if (this is Steerable && hasSaddle()) return true
    val inventoryItems = this is InventoryHolder && inventory.contents.any { it != null && !it.type.isAir }
    val gear = equipment
    return inventoryItems || EquipmentSlot.entries.any { canUseEquipmentSlot(it) && !gear.getItem(it).type.isAir }
}

internal fun Mob.cosmeticArmor(bonus: Double) {
    val armor = getAttribute(Attribute.ARMOR) ?: return
    armor.modifiers.filter { it.key == COSMETIC_ARMOR }.forEach(armor::removeModifier)
    if (bonus > 0) {
        armor.addTransientModifier(AttributeModifier(COSMETIC_ARMOR, bonus, AttributeModifier.Operation.ADD_NUMBER))
    }
}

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
    override fun profile(animal: Animal) = animals.current(animal)

    override fun allows(
        animal: Animal,
        capability: String,
    ): Boolean {
        val allowed = super.allows(animal, capability)
        if (!allowed || capability.removePrefix("manimals:") != "products") return allowed
        val companions = animals.companionLifecycle
        return !animals.storing(animal.id) && companions?.dismissing(animal.id) != true &&
            companions?.pendingProducts(animal.id) == null
    }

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
        if (allows(animal, "riding")) animals.animatorOf(animal)?.ride(animation, pitch, roll)
    }

    override fun equipment(
        animal: Animal,
        effects: List<dev.roxandi.manimals.api.CosmeticEffects>,
    ) {
        if (!allows(animal, "cosmetics")) return
        animals.animatorOf(animal)?.equipment = effects
        body(animal)?.cosmeticArmor(effects.sumOf { it.armor })
    }

    override fun setSkin(
        animal: Animal,
        skin: String?,
    ) = allows(animal, "skins") && animals.setSkin(animal, skin)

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
        val body =
            animals.bodyOf(animal)?.takeIf {
                animals.finishing(animal, codec.id) ||
                    profile(animal)?.let { policy ->
                        // Existing seals must be revocable on an owner change even with documents switched off.
                        policy.allows(codec.id.value) ||
                            (codec.id == PASSPORT && policy.allows("taming")) ||
                            (policy.id == "legacy" && codec.id != BOND)
                    } == true
            } ?: return false
        animals.update(animal) { it.with(codec, value, body.persistentDataContainer.adapterContext) }
        return true
    }

    @Suppress("ReturnCount")
    override fun <T : Any> reserveData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
        deliver: () -> Boolean,
    ): Boolean {
        val before = animals.individualOf(animal) ?: return false
        val id = codec.id
        if (id !in before.sections || !before.profile.allows(id.value)) return false
        if (profile(animal) !== animal.profile) return false
        val body = body(animal) ?: return false
        val reserved = before.with(codec, value, body.persistentDataContainer.adapterContext)
        if (animals.individualOf(animal) !== before || profile(animal) !== before.profile) return false
        animals.update(animal) { reserved }
        val accepted = deliver()
        if (!accepted) animals.restoreSection(animal, id, before, reserved)
        return accepted
    }

    override fun needs(animal: Animal): Map<NamespacedId, Double> = animals.needsOf(animal)

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) {
        if (!needsEnabled || !allows(animal, "needs")) return
        val kept = values.mapValues { it.value.coerceIn(0.0, FULL_SATISFACTION) }
        animals.update(animal) { it.copy(needs = it.needs + kept) }
    }

    override fun weight(animal: Animal): Double = animals.weightOf(animal)

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) {
        if (!needsEnabled || !allows(animal, "needs")) return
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
            ?.takeIf { allows(animal, "pet") }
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
        commandBrain(animal)?.enqueueCommand(name, null, valid)
            ?: PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)

    override fun enqueuePetCommandFrom(
        animal: Animal,
        name: String,
        player: java.util.UUID,
        valid: () -> Boolean,
    ): PetCommandResult =
        commandBrain(animal)?.enqueueCommand(name, player, valid)
            ?: PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) {
        val body = animals.bodyOf(animal) ?: return
        if (amount <= 0 || body.isDead || !animals.canHarm(body)) return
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
        // Checkpoint settlement has already advanced the timer, even if dismissal is later vetoed.
        val scheduled = player == null && product.every != null
        val allowed = if (scheduled) super.allows(animal, "products") else allows(animal, "products")
        if (!allowed || delivery == null) return
        val pending = animals.companionLifecycle?.pendingProducts(animal.id)
        if (pending == null) {
            delivery.produce(animal, product, data, player)
        } else {
            pending.add { delivery.produce(animal, product, data, null) }
        }
    }

    private companion object {
        val BOND = NamespacedId.of("taming")
        val PASSPORT = NamespacedId.of("rp-documents")
    }
}
