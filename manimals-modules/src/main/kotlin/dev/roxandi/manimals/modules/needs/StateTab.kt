package dev.roxandi.manimals.modules.needs

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.needs.domain.NeedIds
import kotlin.math.roundToInt

// Where the state tab sits in the card, and the item of its button.
private const val SLOT = 10
private const val ICON = "minecraft:book"

/** The permission of the state tab; everyone has it unless the server takes it away. */
private const val PERMISSION = "manimals.card.state"

/**
 * The "State" tab of the animal card (P2-08): the needs, the weight, the health and the mood of an animal, read from
 * the API only. A need the species does not track is shown as `gui.card.none`.
 */
internal class StateTab(
    private val services: MAnimals,
) : GuiTab {
    override val id: NamespacedId = NamespacedId.of("state")

    override val slot: Int = SLOT

    override val permission: String = PERMISSION

    override val icon: String = ICON

    override val title: String = "gui.card.tab.state"

    override val lines: List<String> =
        NeedIds.ALL.map { "gui.card.need.$it" } + listOf("gui.card.weight", "gui.card.health", "gui.card.mood")

    override fun values(animal: Animal): Map<String, String> {
        val control = services.control()
        val stored = control.needs(animal)
        val none = services.texts().line("gui.card.none", null)
        val needs =
            NeedIds.ALL.associateWith { need ->
                stored[NamespacedId.of(need)]?.roundToInt()?.toString() ?: none
            }
        return needs +
            mapOf(
                "weight" to share(control.weight(animal)),
                "health" to share(control.health(animal)),
                "mood" to control.mood(animal),
            )
    }

    private fun share(value: Double): String = (value * PERCENT).roundToInt().toString()

    private companion object {
        private const val PERCENT = 100.0
    }
}
