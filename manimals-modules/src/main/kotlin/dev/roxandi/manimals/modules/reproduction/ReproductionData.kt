@file:Suppress("TooManyFunctions")

package dev.roxandi.manimals.modules.reproduction

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.modules.reproduction.domain.Incubation
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

internal data class BreedingState(
    val cooldownUntil: Long = 0,
    val castrated: Boolean = false,
    val pregnancy: Pregnancy? = null,
    val imprint: Imprint? = null,
)

internal data class Pregnancy(
    val sire: ParentSnapshot,
    val species: NamespacedId,
    val due: Long,
    val seed: Long,
    val laid: Int = 0,
)

internal data class ParentSnapshot(
    override val id: UUID,
    override val species: NamespacedId,
    private val inherited: Offspring,
) : Animal {
    override val genes get() = inherited.genes
    override val personality get() = inherited.personality
    override val traits get() = inherited.traits
}

internal data class FertileEgg(
    val id: UUID,
    val species: NamespacedId,
    val breedingSpecies: NamespacedId,
    val sire: UUID,
    val dam: UUID,
    val inherited: Offspring,
    val incubation: Incubation = Incubation(),
    val profile: String = "legacy",
)

internal object ReproductionData : ModuleDataCodec<BreedingState> {
    override val id = NamespacedId.of("reproduction")
    override val version = 1

    override fun encode(
        value: BreedingState,
        into: PersistentDataContainer,
    ) {
        into.time("cooldown", value.cooldownUntil)
        into.flag("castrated", value.castrated)
        value.pregnancy?.let { pregnancy ->
            into.section("pregnancy") {
                text("sire", pregnancy.sire.id.toString())
                text("sire_species", pregnancy.sire.species.value)
                text("species", pregnancy.species.value)
                time("due", pregnancy.due)
                time("seed", pregnancy.seed)
                set(key("laid"), PersistentDataType.INTEGER, pregnancy.laid)
                writeOffspring(Offspring(pregnancy.sire.genes, pregnancy.sire.traits, pregnancy.sire.personality))
            }
        }
        value.imprint?.let { imprint ->
            into.section("imprint") {
                text("player", imprint.player.toString())
                set(key("trust"), PersistentDataType.DOUBLE, imprint.trust)
                flag("owner", imprint.owner)
            }
        }
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): BreedingState =
        BreedingState(
            cooldownUntil = from.time("cooldown"),
            castrated = from.flag("castrated"),
            pregnancy =
                from.section("pregnancy")?.let { data ->
                    Pregnancy(
                        sire = ParentSnapshot(data.uuid("sire"), data.species("sire_species"), data.offspring()),
                        species = data.species("species"),
                        due = data.time("due"),
                        seed = data.time("seed"),
                        laid = data.getOrDefault(key("laid"), PersistentDataType.INTEGER, 0).coerceAtLeast(0),
                    )
                },
            imprint =
                from.section("imprint")?.let { data ->
                    Imprint(
                        data.uuid("player"),
                        data.getOrDefault(key("trust"), PersistentDataType.DOUBLE, 0.0),
                        data.flag("owner"),
                    )
                },
        )
}

internal fun PersistentDataContainer.egg(): FertileEgg? =
    section("fertile_egg")?.let { data ->
        require(data.time("version") == 1L) { "unknown fertile egg data version" }
        FertileEgg(
            data.uuid("id"),
            data.species("species"),
            data.species("breeding_species"),
            data.uuid("sire"),
            data.uuid("dam"),
            data.offspring(),
            Incubation(data.time("progress").coerceAtLeast(0), data.time("cold").coerceAtLeast(0)),
            data.get(key("profile"), PersistentDataType.STRING) ?: "legacy",
        )
    }

internal fun PersistentDataContainer.writeEgg(egg: FertileEgg) {
    section("fertile_egg") {
        time("version", 1L)
        text("id", egg.id.toString())
        text("species", egg.species.value)
        text("breeding_species", egg.breedingSpecies.value)
        if (egg.profile != "legacy") text("profile", egg.profile)
        text("sire", egg.sire.toString())
        text("dam", egg.dam.toString())
        time("progress", egg.incubation.progress)
        time("cold", egg.incubation.cold)
        writeOffspring(egg.inherited)
    }
}

private fun PersistentDataContainer.writeOffspring(offspring: Offspring) {
    section("genes") {
        offspring.genes.forEach { (name, value) ->
            when (value) {
                is Gene.Number -> set(key(name), PersistentDataType.DOUBLE, value.value)
                is Gene.Alleles -> set(key(name), PersistentDataType.LIST.strings(), listOf(value.first, value.second))
            }
        }
    }
    section("personality") {
        offspring.personality.forEach { (name, value) -> set(key(name), PersistentDataType.DOUBLE, value) }
    }
    set(key("traits"), PersistentDataType.LIST.strings(), offspring.traits.sorted())
}

private fun PersistentDataContainer.offspring(): Offspring {
    val genes = section("genes")
    val alleles = PersistentDataType.LIST.strings()
    val personality = section("personality")
    return Offspring(
        genes =
            genes?.keys.orEmpty().associate { name ->
                val gene =
                    if (genes?.has(name, PersistentDataType.DOUBLE) == true) {
                        Gene.Number(checkNotNull(genes.get(name, PersistentDataType.DOUBLE)))
                    } else {
                        val pair = genes?.get(name, alleles).orEmpty()
                        require(pair.size == 2) { "invalid alleles for $name" }
                        Gene.Alleles(pair[0], pair[1])
                    }
                name.key to gene
            },
        traits = get(key("traits"), alleles).orEmpty().toSet(),
        personality =
            personality?.keys.orEmpty().associate { name ->
                name.key to requireNotNull(personality?.get(name, PersistentDataType.DOUBLE))
            },
    )
}

private fun PersistentDataContainer.flag(name: String): Boolean = get(key(name), PersistentDataType.BOOLEAN) == true

private fun PersistentDataContainer.flag(
    name: String,
    value: Boolean,
) = set(key(name), PersistentDataType.BOOLEAN, value)

private fun PersistentDataContainer.time(name: String): Long = getOrDefault(key(name), PersistentDataType.LONG, 0L)

private fun PersistentDataContainer.time(
    name: String,
    value: Long,
) = set(key(name), PersistentDataType.LONG, value)

private fun PersistentDataContainer.text(
    name: String,
    value: String,
) = set(key(name), PersistentDataType.STRING, value)

private fun PersistentDataContainer.species(name: String): NamespacedId =
    requireNotNull(get(key(name), PersistentDataType.STRING)?.let(NamespacedId::parse)) { "invalid $name" }

private fun PersistentDataContainer.uuid(name: String): UUID =
    UUID.fromString(requireNotNull(get(key(name), PersistentDataType.STRING)) { "missing $name" })

private fun PersistentDataContainer.section(name: String): PersistentDataContainer? =
    get(key(name), PersistentDataType.TAG_CONTAINER)

private fun PersistentDataContainer.section(
    name: String,
    fill: PersistentDataContainer.() -> Unit,
) = set(key(name), PersistentDataType.TAG_CONTAINER, adapterContext.newPersistentDataContainer().apply(fill))

// SimulationTurn exposes the capped interval only. Read the existing save timestamp during catch-up.
internal fun lastSavedTick(holder: PersistentDataContainer): Long? =
    holder.section("individual")?.get(key("seen_at"), PersistentDataType.LONG)

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
