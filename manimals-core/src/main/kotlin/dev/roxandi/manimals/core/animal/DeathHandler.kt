package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.DropTable
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.LootContext
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.inventory.ItemStack
import kotlin.math.roundToInt

// The stream of the seed of an animal that its drop is rolled from.
private const val DEATH_STREAM = 2L

// The prefix of a cause such as `disease:flu`.
private const val DISEASE = "disease:"

/**
 * The death of an animal (R-HLTH-04, R-HLTH-05). It publishes [AnimalDeathEvent], hands the death to a loot plugin
 * that has the `death_loot:` table of the species, and otherwise drops the own `drops:` of the species. Vanilla drops
 * stay only when the species names neither. A carrier drops nothing. Call it from the death event of the body.
 */
internal class DeathHandler(
    private val animals: AnimalBinder,
    private val species: Species,
    private val items: ItemProviders,
    private val loot: () -> Collection<LootProvider>,
    private val fire: (AnimalDeathEvent) -> Unit,
) {
    /** Rolls the loot of [event]; false when the dead entity is not an animal. */
    fun handle(event: EntityDeathEvent): Boolean {
        val animal = animals.get(event.entity)
        val spec = animal?.let { species.get(it.species) }
        if (animal == null || spec == null) return false
        val cause = animal.deathCause ?: deathCause(event)
        val killer = killerOf(event)
        val where = event.entity.location
        fire(AnimalDeathEvent(animal, cause, killer, where))
        val carrier = spec.body is BodySpec.Carrier
        val context = LootContext(animal, spec, animal.breed, animal.weight, cause, killer, event.entity, where)
        // An external table wins over the own drops of the species (R-HLTH-05).
        val external = tableOf(spec, context)
        if (external || carrier || spec.drops.entries.isNotEmpty()) {
            event.drops.clear()
            if (carrier) event.droppedExp = 0
        }
        if (!external && !carrier) {
            val random = SeededRandom(animal.seed).stream(DEATH_STREAM)
            event.drops += dropOf(spec.drops, animal.weight, cause, random, items)
        }
        return true
    }

    /** Whether a loot plugin has and rolled the `death_loot:` table of [spec]. */
    private fun tableOf(
        spec: CompiledSpecies,
        context: LootContext,
    ): Boolean {
        val table = spec.deathLoot ?: return false
        return loot().firstOrNull { it.namespace == table.provider }?.drop(table.id, context) ?: false
    }
}

/** The own `drops:` of a species for an animal of [weight] that died of [cause] (R-HLTH-05). */
internal fun dropOf(
    table: DropTable,
    weight: Double,
    cause: String,
    random: RandomSource,
    items: ItemProviders,
): List<ItemStack> {
    val diseased = cause.startsWith(DISEASE)
    val share = weight.coerceIn(0.0, 1.0)
    return table.entries.mapNotNull { entry ->
        if (entry.causes.isNotEmpty() && cause !in entry.causes) return@mapNotNull null
        // A thinner animal drops less often.
        val chance = entry.chance * share
        if (chance <= 0.0 || (chance < 1.0 && random.nextDouble() >= chance)) return@mapNotNull null
        val span = entry.amount.last - entry.amount.first
        val rolled = entry.amount.first + if (span > 0) random.nextInt(span + 1) else 0
        val amount = if (diseased) (rolled * table.diseasedMult).roundToInt().coerceAtLeast(1) else rolled
        items.item(entry.item, amount)
    }
}

/** Who killed the body, with a projectile counted as its shooter; null for a death without an attacker. */
internal fun killerOf(event: EntityDeathEvent): Entity? {
    val damager = (event.entity.lastDamageCause as? EntityDamageByEntityEvent)?.damager ?: return null
    return (damager as? Projectile)?.shooter as? Entity ?: damager
}

/** The reason of the death (R-HLTH-04), as the last damage describes it. */
internal fun deathCause(event: EntityDeathEvent): String {
    val damage = event.entity.lastDamageCause ?: return DeathCauses.OTHER
    return when (val killer = killerOf(event)) {
        is Player -> {
            DeathCauses.PLAYER
        }

        is Mob -> {
            DeathCauses.PREDATOR
        }

        else -> {
            if (damage.cause == DamageCause.STARVATION) {
                DeathCauses.STARVATION
            } else {
                DeathCauses.ENVIRONMENT
            }
        }
    }
}
