package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.UUID

/** The API a card test needs: the species, the animals of the entities and the text of the keys. */
internal class CardServices(
    private val speciesById: Map<NamespacedId, CompiledSpecies> = emptyMap(),
    private val animalsById: Map<UUID, Animal> = emptyMap(),
    private val cardSettings: CardSettings = CardSettings(),
) : MAnimals {
    override fun animals(): Animals =
        object : Animals {
            override fun get(entity: Entity): Animal? = animalsById[entity.uniqueId]
        }

    override fun species(): Species =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = speciesById[id]

            override fun all(): Collection<CompiledSpecies> = speciesById.values
        }

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = error("not used")

    /** The key with its values after it, so a test sees which lang key a card shows and with what. */
    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String {
                val tail = values.entries.sortedBy { it.key }.joinToString(";") { (name, value) -> "$name=$value" }
                return if (tail.isEmpty()) key else "$key|$tail"
            }
        }

    override fun card(): CardSettings = cardSettings
}

/** One animal of a test. */
internal class CardAnimal(
    override val species: NamespacedId,
    override val id: UUID = UUID.randomUUID(),
    override val needs: Map<NamespacedId, Double> = emptyMap(),
    override val weight: Double = 1.0,
) : Animal

/** One tab of a test: what the card should show and who may see it. */
internal class CardTab(
    override val id: NamespacedId,
    override val slot: Int,
    override val permission: String? = null,
    override val icon: String = "minecraft:book",
    override val title: String = "tab.title",
    override val lines: List<String> = listOf("tab.line"),
    private val shown: Map<String, String> = mapOf("value" to "42"),
) : GuiTab {
    override fun values(animal: Animal): Map<String, String> = shown
}
