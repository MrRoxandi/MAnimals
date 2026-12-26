package dev.roxandi.manimals.modules.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.engine.life.atOldStage
import dev.roxandi.manimals.modules.products.domain.Average
import dev.roxandi.manimals.modules.products.domain.Cooldown
import dev.roxandi.manimals.modules.products.domain.ProductItem
import dev.roxandi.manimals.modules.products.domain.ProductItemFormat
import dev.roxandi.manimals.modules.products.domain.ProductQuality
import dev.roxandi.manimals.modules.products.domain.ProductTimer
import dev.roxandi.manimals.modules.products.domain.Productivity
import dev.roxandi.manimals.modules.products.domain.QualityInput
import dev.roxandi.manimals.modules.products.domain.QualityWeights
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The defaults of the products module. The age of an animal does not reach the module yet, so the default is used for
 * every animal (TODO(Q-241)). The formula of `products.quality` is fixed in code (TODO(Q-247)).
 */
public data class ProductsSettings(
    public val weights: QualityWeights = QualityWeights(),
    /** The share of the `yield` gene of an animal that has none, or whose species gives no bounds for it. */
    public val yield: Double = DEFAULT_YIELD,
    // TODO(Q-241): the age of an animal is not in the Animal API; a prime-age animal is assumed.
    public val age: Double = DEFAULT_AGE,
    /** The most products one turn gives; a catch-up after a long unload drops the rest instead of a flood of items. */
    public val perTurnMax: Int = DEFAULT_PER_TURN,
) {
    private companion object {
        const val DEFAULT_YIELD = 0.5
        const val DEFAULT_AGE = 1.0
        const val DEFAULT_PER_TURN = 8
    }
}

private val COMFORT = NamespacedId.of("comfort")
private const val YIELD_GENE = "yield"

/**
 * Products that come on a timer or by an action, with their quality (R-PRD-03, R-PRD-04). The products of a species
 * are its `products:` section. A timer product is given to the station of the product or to the ground at the animal;
 * an action product is given to the player who right-clicked with the [ProductSpec.tool]. Either way the item carries
 * the data of [ProductItemFormat], and the behavior of the animal gets the event `product` with its `product`,
 * `quality` and `station`. Timers are checkpointed with the body.
 * The module reads the needs only through the API and knows the `comfort` need
 * by its id: modules never import each other.
 */
public class ProductsModule(
    private val services: MAnimals,
    private val settings: ProductsSettings = ProductsSettings(),
    private val specs: (NamespacedId) -> Collection<ProductSpec> = {
        services
            .species()
            .get(it)
            ?.products
            ?.values
            .orEmpty()
    },
    private val yieldOf: (Animal) -> Double = { yieldShare(services, it, settings.yield) },
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("products")

    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("needs"))

    private val states = ConcurrentHashMap<UUID, MutableMap<String, ProductState>>()

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(ProductData)
    }

    override fun onDisable() = states.clear()

    override fun onCheckpoint(animal: Animal) {
        val state = states[animal.id] ?: return
        services.control().writeData(animal, ProductData, state.mapValues { it.value.snapshot() })
    }

    override fun onForget(animal: Animal) = onDematerialize(animal)

    override fun onDematerialize(animal: Animal) {
        states.remove(animal.id)
    }

    private fun products(animal: Animal): MutableMap<String, ProductState>? =
        try {
            states.getOrPut(animal.id) {
                val saved = services.control().readData(animal, ProductData).orEmpty()
                saved.mapValuesTo(ConcurrentHashMap()) { ProductState(it.value) }
            }
        } catch (_: IllegalArgumentException) {
            // Leave unreadable or newer progress intact and never grant fresh cooldowns.
            null
        }

    override fun onSimulate(turn: SimulationTurn) {
        val list = specs(turn.animal.species)
        if (list.isEmpty()) return
        val control = services.control()
        val species = services.species().get(turn.animal.species)
        val byProduct = products(turn.animal) ?: return
        val needs = control.needs(turn.animal)
        list.forEach { spec ->
            val every = every(spec, species, turn.animal.stage)
            val state = byProduct.getOrPut(spec.id) { ProductState() }
            state.average.add(satisfaction(needs), turn.elapsed)
            state.cooldown.tick(turn.elapsed)
            val due = state.timer(every)?.step(turn.elapsed) ?: 0
            repeat(
                minOf(due, settings.perTurnMax),
            ) { give(turn.animal, spec, quality(turn.animal, state, needs), null) }
            if (due > 0) state.average.reset()
        }
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        val tool = item.type.key.toString()
        val spec = specs(animal.species).firstOrNull { it.tool == tool } ?: return false
        // The click is the animal's even when the cooldown is not over, so that vanilla does not milk it either.
        act(animal, spec)?.let { give(animal, spec, it, player) }
        return true
    }

    /**
     * The action of [spec] on [animal], such as milking with a bucket: the quality of the product, or null while the
     * cooldown of the product is not over (R-PRD-03).
     */
    public fun act(
        animal: Animal,
        spec: ProductSpec,
    ): Int? {
        val control = services.control()
        if (!control.allows(animal, "products")) return null
        val product = products(animal)?.getOrPut(spec.id) { ProductState() }
        return product?.takeIf { it.cooldown.take(spec.cooldown) }?.let { state ->
            quality(animal, state, control.needs(animal)).also { state.average.reset() }
        }
    }

    private fun give(
        animal: Animal,
        spec: ProductSpec,
        quality: Int,
        player: Player?,
    ) {
        val control = services.control()
        val data = ProductItem(spec.id, animal.species.toString(), null, quality, control.farm(animal))
        control.produce(animal, spec, ProductItemFormat.encode(data), player)
        val args =
            buildMap<String, Any> {
                put("product", spec.id)
                put("quality", quality)
                spec.station?.let { put("station", it) }
            }
        control.emit(animal, EVENT, args)
    }

    private fun quality(
        animal: Animal,
        state: ProductState,
        needs: Map<NamespacedId, Double>,
    ): Int {
        val satisfaction = state.average.mean() ?: satisfaction(needs)
        val comfort = needs[COMFORT] ?: satisfaction
        return ProductQuality.of(
            QualityInput(satisfaction, comfort, yieldOf(animal), settings.age),
            settings.weights,
        )
    }

    private class ProductState(
        saved: ProductProgress? = null,
    ) {
        val cooldown = Cooldown(0)
        val average = Average()
        private var every = saved?.period?.takeIf { it > 0 }
        private var timer: ProductTimer? = every?.let(::ProductTimer)

        init {
            if (saved != null) {
                cooldown.take()
                cooldown.tick(saved.sinceAction)
                average.add(saved.mean, saved.span)
                timer?.step(saved.progress)
            }
        }

        fun snapshot() =
            ProductProgress(
                every ?: 0L,
                timer?.progress ?: 0L,
                cooldown.sinceAction,
                average.mean() ?: 0.0,
                average.span,
            )

        /** The timer of the product; a share of R-LIFE-04 that changed starts it again. */
        fun timer(every: Long?): ProductTimer? {
            if (every != this.every) {
                this.every = every
                timer = every?.let(::ProductTimer)
            }
            return timer
        }
    }

    public companion object {
        /** The behavior event of a product; its arguments are `product`, `quality` and `station` when there is one. */
        public const val EVENT: String = "product"
    }
}

// Where the yield gene of [animal] lies within the bounds of its species, 0…1; [fallback] when there is no such gene.
private fun yieldShare(
    services: MAnimals,
    animal: Animal,
    fallback: Double,
): Double {
    val value = animal.geneNumbers[YIELD_GENE]
    val bounds =
        services
            .species()
            .get(animal.species)
            ?.genes
            ?.get(YIELD_GENE) as? GeneSpec.Range
    return if (value == null || bounds == null || bounds.max <= bounds.min) {
        fallback
    } else {
        ((value - bounds.min) / (bounds.max - bounds.min)).coerceIn(0.0, 1.0)
    }
}

private fun satisfaction(needs: Map<NamespacedId, Double>): Double =
    if (needs.isEmpty()) 0.0 else needs.values.average()

// R-LIFE-04: an old animal gives its products by the share the aging of its species asks for.
private fun every(
    spec: ProductSpec,
    species: CompiledSpecies?,
    stage: String?,
): Long? = spec.every?.let { Productivity.period(it, atOldStage(stage, species?.aging?.productivity ?: 1.0)) }
