package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.persistence.PersistentDataAdapterContext
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

private fun key(name: String) = NamespacedKey(NamespacedId.DEFAULT_NAMESPACE, name)

private val INDIVIDUAL = key("individual")
private val VERSION = key("version")
private val PROFILE = key("profile")
private val ID = key("id")
private val SPECIES = key("species")
private val BREED = key("breed")
private val SKIN = key("skin")
private val VARIANT = key("variant")
private val SEED = key("seed")
private val GENES = key("genes")
private val PERSONALITY = key("personality")
private val EMOTIONS = key("emotions")
private val EMOTIONS_AT = key("emotions_at")
private val NEEDS = key("needs")
private val WEIGHT = key("weight")
private val MODULES = key("modules")
private val LOADED_TICKS = key("loaded_ticks")
private val SEEN_AT = key("seen_at")
private val BEHAVIOR = key("behavior")
private val DEATH_CAUSE = key("death_cause")
private val STAGE = key("stage")
private val STAGE_TICKS = key("stage_ticks")
private val BONUS_DAY = key("bonus_day")
private val BONUS_GIVEN = key("bonus_given")
private val TRAITS = key("traits")

/** Whether something is saved as an individual on this entity, readable or not. */
internal val Entity.hasIndividual: Boolean
    get() = persistentDataContainer.has(INDIVIDUAL)

internal fun Entity.clearIndividual() = persistentDataContainer.remove(INDIVIDUAL)

/** Rewrites the data of one format version into the next, in place. */
public typealias IndividualMigration = (PersistentDataContainer) -> Unit

/**
 * The migrations of the plugin. Version 2 added the time of the animal, version 3 its behavior, version 4 its
 * character and emotions, version 5 its needs and weight, version 6 the cause of its death, version 7 its stage,
 * version 8 its traits, version 9 its natural colour, version 10 its profile.
 */
internal val INDIVIDUAL_MIGRATIONS: List<IndividualMigration> =
    listOf(
        { data -> data.set(LOADED_TICKS, PersistentDataType.LONG, 0) },
        // The behavior is optional: an older animal starts its behavior from the beginning.
        { },
        // The character of an older animal is rolled on its next load, and it has no emotions yet.
        { },
        // An older animal has no needs yet; the needs module fills them on its next load (R-SIM-07).
        { },
        // The cause of a death is optional: an older animal has not died.
        { },
        // An older animal has no stage yet; it starts in the stage its species starts in (R-LIFE-01).
        { },
        // An older animal has no traits; only a newborn inherits them (R-GEN-04).
        { },
        // Keep the original appearance of existing animals; never reroll on load.
        { },
        { data -> data.set(PROFILE, PersistentDataType.STRING, "legacy") },
    )

/**
 * Saves an [Individual] under `manimals:individual`. The data carries its format version; [migrations] bring older
 * data up to date, the first one from version 1 to 2. A change of the format adds a migration here.
 */
public class IndividualCodec(
    private val migrations: List<IndividualMigration> = INDIVIDUAL_MIGRATIONS,
) {
    /** The version [write] produces. */
    public val version: Int = migrations.size + 1

    /** Replaces the individual saved in [holder]. */
    @Suppress("CyclomaticComplexMethod")
    public fun write(
        holder: PersistentDataContainer,
        individual: Individual,
    ) {
        val context = holder.adapterContext
        val data = context.newPersistentDataContainer()
        data.set(VERSION, PersistentDataType.INTEGER, version)
        data.set(PROFILE, PersistentDataType.STRING, individual.profile.id)
        data.set(ID, PersistentDataType.STRING, individual.id.toString())
        data.set(SPECIES, PersistentDataType.STRING, individual.species.value)
        individual.breed?.let { data.set(BREED, PersistentDataType.STRING, it) }
        individual.skin?.let { data.set(SKIN, PersistentDataType.STRING, it) }
        individual.variant?.let { data.set(VARIANT, PersistentDataType.STRING, it) }
        data.set(SEED, PersistentDataType.LONG, individual.seed)
        val genes = context.newPersistentDataContainer()
        individual.genes.forEach { (name, gene) ->
            when (gene) {
                is Gene.Number -> {
                    genes.set(key(name), PersistentDataType.DOUBLE, gene.value)
                }

                is Gene.Alleles -> {
                    genes.set(key(name), PersistentDataType.LIST.strings(), listOf(gene.first, gene.second))
                }
            }
        }
        data.set(GENES, PersistentDataType.TAG_CONTAINER, genes)
        data.set(PERSONALITY, PersistentDataType.TAG_CONTAINER, numbers(context, individual.personality))
        data.set(EMOTIONS, PersistentDataType.TAG_CONTAINER, numbers(context, individual.emotions))
        data.set(EMOTIONS_AT, PersistentDataType.LONG, individual.emotionsAt)
        val needs = context.newPersistentDataContainer()
        individual.needs.forEach { (need, value) ->
            needs.set(NamespacedKey(need.namespace, need.path), PersistentDataType.DOUBLE, value)
        }
        data.set(NEEDS, PersistentDataType.TAG_CONTAINER, needs)
        data.set(WEIGHT, PersistentDataType.DOUBLE, individual.weight)
        val modules = context.newPersistentDataContainer()
        individual.sections.forEach { (id, section) ->
            modules.set(NamespacedKey(id.namespace, id.path), PersistentDataType.TAG_CONTAINER, section)
        }
        data.set(MODULES, PersistentDataType.TAG_CONTAINER, modules)
        data.set(LOADED_TICKS, PersistentDataType.LONG, individual.loadedTicks)
        individual.seenAt?.let { data.set(SEEN_AT, PersistentDataType.LONG, it) }
        individual.behavior?.let {
            data.set(BEHAVIOR, PersistentDataType.TAG_CONTAINER, BehaviorCodec.write(data.adapterContext, it))
        }
        individual.deathCause?.let { data.set(DEATH_CAUSE, PersistentDataType.STRING, it) }
        individual.stage?.let { data.set(STAGE, PersistentDataType.STRING, it) }
        if (individual.stageTicks != 0L) data.set(STAGE_TICKS, PersistentDataType.LONG, individual.stageTicks)
        individual.bonusDay?.let { data.set(BONUS_DAY, PersistentDataType.LONG, it) }
        if (individual.bonusGiven != 0L) data.set(BONUS_GIVEN, PersistentDataType.LONG, individual.bonusGiven)
        data.set(TRAITS, PersistentDataType.LIST.strings(), individual.traits.toList())
        holder.set(INDIVIDUAL, PersistentDataType.TAG_CONTAINER, data)
    }

    /**
     * The individual of [holder], or null when there is none. Data that is broken or was written by a newer version
     * of the plugin throws [IllegalArgumentException]. Reading never changes [holder].
     */
    public fun read(holder: PersistentDataContainer): Individual? {
        if (INDIVIDUAL !in holder.keys) return null
        val data = holder.required(INDIVIDUAL, PersistentDataType.TAG_CONTAINER)
        val stored = data.required(VERSION, PersistentDataType.INTEGER)
        require(stored in 1..version) { "format $stored is not supported, this version reads 1..$version" }
        migrations.drop(stored - 1).forEach { it(data) }
        val genes = data.required(GENES, PersistentDataType.TAG_CONTAINER)
        val modules = data.required(MODULES, PersistentDataType.TAG_CONTAINER)
        val species = data.required(SPECIES, PersistentDataType.STRING)
        return Individual(
            profile =
                data.required(PROFILE, PersistentDataType.STRING).let {
                    if (it == "legacy") AnimalProfile.LEGACY else AnimalProfile(it)
                },
            id = UUID.fromString(data.required(ID, PersistentDataType.STRING)),
            species = requireNotNull(NamespacedId.parse(species)) { "not a species id: $species" },
            breed = data.get(BREED, PersistentDataType.STRING),
            skin = data.get(SKIN, PersistentDataType.STRING),
            variant = data.get(VARIANT, PersistentDataType.STRING),
            seed = data.required(SEED, PersistentDataType.LONG),
            genes = genes.keys.associate { it.key to gene(genes, it) },
            personality = data.get(PERSONALITY, PersistentDataType.TAG_CONTAINER)?.doubles().orEmpty(),
            emotions = data.get(EMOTIONS, PersistentDataType.TAG_CONTAINER)?.doubles().orEmpty(),
            emotionsAt = data.get(EMOTIONS_AT, PersistentDataType.LONG) ?: 0,
            needs = needs(data),
            weight = data.get(WEIGHT, PersistentDataType.DOUBLE) ?: 1.0,
            sections =
                modules.keys.associate {
                    NamespacedId.of(it.namespace, it.key) to modules.required(it, PersistentDataType.TAG_CONTAINER)
                },
            loadedTicks = data.required(LOADED_TICKS, PersistentDataType.LONG),
            seenAt = data.get(SEEN_AT, PersistentDataType.LONG),
            behavior = data.get(BEHAVIOR, PersistentDataType.TAG_CONTAINER)?.let(BehaviorCodec::read),
            deathCause = data.get(DEATH_CAUSE, PersistentDataType.STRING),
            stage = data.get(STAGE, PersistentDataType.STRING),
            stageTicks = data.get(STAGE_TICKS, PersistentDataType.LONG) ?: 0,
            bonusDay = data.get(BONUS_DAY, PersistentDataType.LONG),
            bonusGiven = data.get(BONUS_GIVEN, PersistentDataType.LONG) ?: 0,
            traits = data.get(TRAITS, PersistentDataType.LIST.strings())?.toSet().orEmpty(),
        )
    }

    private fun gene(
        genes: PersistentDataContainer,
        name: NamespacedKey,
    ): Gene {
        if (genes.has(name, PersistentDataType.DOUBLE)) {
            return Gene.Number(genes.required(name, PersistentDataType.DOUBLE))
        }
        val alleles = genes.required(name, PersistentDataType.LIST.strings())
        require(alleles.size == 2) { "gene ${name.key} has ${alleles.size} alleles" }
        return Gene.Alleles(alleles[0], alleles[1])
    }
}

internal fun <C : Any> PersistentDataContainer.required(
    key: NamespacedKey,
    type: PersistentDataType<*, C>,
): C = requireNotNull(if (has(key, type)) get(key, type) else null) { "${key.key} is missing or of a wrong type" }

// Character axes and emotions are plain names to a strength.
private fun numbers(
    context: PersistentDataAdapterContext,
    values: Map<String, Double>,
): PersistentDataContainer {
    val container = context.newPersistentDataContainer()
    values.forEach { (name, value) -> container.set(key(name), PersistentDataType.DOUBLE, value) }
    return container
}

private fun PersistentDataContainer.doubles(): Map<String, Double> =
    keys.associate { it.key to required(it, PersistentDataType.DOUBLE) }

private fun needs(data: PersistentDataContainer): Map<NamespacedId, Double> {
    val container = data.get(NEEDS, PersistentDataType.TAG_CONTAINER) ?: return emptyMap()
    return container.keys.associate { key ->
        NamespacedId.of(key.namespace, key.key) to container.required(key, PersistentDataType.DOUBLE)
    }
}
