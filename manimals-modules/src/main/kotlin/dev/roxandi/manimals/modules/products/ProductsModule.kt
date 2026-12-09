package dev.roxandi.manimals.modules.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.modules.products.domain.Average
import dev.roxandi.manimals.modules.products.domain.Cooldown
import dev.roxandi.manimals.modules.products.domain.ProductQuality
import dev.roxandi.manimals.modules.products.domain.ProductTimer
import dev.roxandi.manimals.modules.products.domain.QualityInput
import dev.roxandi.manimals.modules.products.domain.QualityWeights
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * One product of a species (R-PRD-03): a timer product comes every [everyTicks] game ticks, an action product (milking,
 * shearing) comes at most once per [cooldownTicks]. [station] is where the product goes, such as `nest` (R-STN-01).
 */
public data class ProductSpec(
    public val id: String,
    public val everyTicks: Long? = null,
    public val cooldownTicks: Long = 0L,
    public val station: String? = null,
)

/**
 * The defaults of the products module. The age and the yield gene do not reach the module yet, so their defaults are
 * used for every animal (see TODO(Q-240) and TODO(Q-241)).
 */
// TODO(Q-247): `products.quality` is a fixed formula; a Formula of the content is not read yet.
public data class ProductsSettings(
    public val weights: QualityWeights = QualityWeights(),
    // TODO(Q-240): the yield gene is not in the Animal API; the middle of the bounds is used.
    public val yield: Double = DEFAULT_YIELD,
    // TODO(Q-241): the age of an animal is not in the Animal API; a prime-age animal is assumed.
    public val age: Double = DEFAULT_AGE,
) {
    private companion object {
        const val DEFAULT_YIELD = 0.5
        const val DEFAULT_AGE = 1.0
    }
}

private val COMFORT = NamespacedId.of("comfort")

/**
 * Products that come on a timer or by an action, with their quality (R-PRD-03, R-PRD-04). A product is an event
 * `product` for the behavior of the animal with its `product`, `quality` and `station`; the behavior puts the item
 * into the station. The products of a species come from [specs], which the content does not fill yet (TODO(Q-242)).
 * The state lives in memory, so a restart starts the timers again (TODO(Q-243)). The module reads the needs only
 * through the API and knows the `comfort` need by its id: modules never import each other.
 */
public class ProductsModule(
    private val services: MAnimals,
    private val specs: (NamespacedId) -> List<ProductSpec> = { emptyList() },
    private val settings: ProductsSettings = ProductsSettings(),
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("products")

    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("needs"))

    private val states = ConcurrentHashMap<UUID, MutableMap<String, ProductState>>()

    override fun onSimulate(turn: SimulationTurn) {
        val list = specs(turn.animal.species)
        if (list.isEmpty()) return
        val control = services.control()
        val byProduct = states.getOrPut(turn.animal.id) { ConcurrentHashMap() }
        val needs = control.needs(turn.animal)
        list.forEach { spec ->
            val state = byProduct.getOrPut(spec.id) { ProductState(spec) }
            state.average.add(satisfaction(needs), turn.elapsed)
            state.cooldown.tick(turn.elapsed)
            val due = state.timer?.step(turn.elapsed) ?: 0
            repeat(due) {
                control.emit(turn.animal, EVENT, args(spec, quality(state, needs)))
            }
            if (due > 0) state.average.reset()
        }
    }

    /**
     * The action of [productId] on [animal], such as milking with a bucket: the quality of the product, or null when
     * the species has no such product or its cooldown is not over (R-PRD-03). The caller gives the item and sends
     * the event; the wiring of the actions to the players is TODO(Q-244).
     */
    public fun act(
        animal: Animal,
        productId: String,
    ): Int? {
        val spec = specs(animal.species).firstOrNull { it.id == productId } ?: return null
        val control = services.control()
        return stateOf(animal, spec).takeIf { it.cooldown.take() }?.let { state ->
            quality(state, control.needs(animal)).also { state.average.reset() }
        }
    }

    private fun stateOf(
        animal: Animal,
        spec: ProductSpec,
    ): ProductState = states.getOrPut(animal.id) { ConcurrentHashMap() }.getOrPut(spec.id) { ProductState(spec) }

    private fun quality(
        state: ProductState,
        needs: Map<NamespacedId, Double>,
    ): Int {
        val satisfaction = state.average.mean() ?: satisfaction(needs)
        val comfort = needs[COMFORT] ?: satisfaction
        return ProductQuality.of(
            QualityInput(satisfaction, comfort, settings.yield, settings.age),
            settings.weights,
        )
    }

    private fun args(
        spec: ProductSpec,
        quality: Int,
    ): Map<String, Any> =
        buildMap {
            put("product", spec.id)
            put("quality", quality)
            spec.station?.let { put("station", it) }
        }

    // The mean of the satisfactions of the needs of an animal; none known counts as no satisfaction.
    private fun satisfaction(needs: Map<NamespacedId, Double>): Double =
        if (needs.isEmpty()) 0.0 else needs.values.average()

    private class ProductState(
        spec: ProductSpec,
    ) {
        val timer: ProductTimer? = spec.everyTicks?.let(::ProductTimer)
        val cooldown = Cooldown(spec.cooldownTicks)
        val average = Average()
    }

    public companion object {
        /** The behavior event of a product; its arguments are `product`, `quality` and `station` when there is one. */
        public const val EVENT: String = "product"
    }
}
