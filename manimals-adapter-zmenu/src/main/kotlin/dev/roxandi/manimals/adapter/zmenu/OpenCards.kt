package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.MAnimals
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * What the buttons of the card show (P2-08). The card of zMenu is built once from the tabs, so its texts are
 * placeholders; this class answers them with the animal the player opened and in the language of the player. Every
 * text of a tab is a `lang` key there: the module that owns the tab gives the values, the adapter localizes them.
 */
internal class OpenCards(
    private val services: MAnimals,
    private val tabs: () -> List<GuiTab>,
) {
    private val open = ConcurrentHashMap<UUID, Animal>()

    /** Remembers the animal [player] opened the card of. */
    fun opened(
        player: Player,
        animal: Animal,
    ) {
        open[player.uniqueId] = animal
    }

    /** Forgets the card of [player]. */
    fun closed(player: Player) {
        open.remove(player.uniqueId)
    }

    /**
     * The text of the placeholder after `%zmenu_manimals_`, or null when [player] has no card open or no longer has
     * the permission of the tab.
     */
    fun value(
        player: Player,
        token: String,
    ): String? {
        val animal = open[player.uniqueId] ?: return null
        return if (token == CARD_TITLE) {
            services.texts().line("gui.card.title", player, mapOf("name" to name(animal)))
        } else {
            tabValue(player, animal, token)
        }
    }

    private fun tabValue(
        player: Player,
        animal: Animal,
        token: String,
    ): String? =
        tabs()
            .getOrNull(token.substringBefore('_').toIntOrNull() ?: NOT_A_TAB)
            ?.takeIf { tab -> tab.permission?.let { player.hasPermission(it) } ?: true }
            ?.let { tab -> line(player, animal, tab, token.substringAfter('_', "")) }

    private fun line(
        player: Player,
        animal: Animal,
        tab: GuiTab,
        suffix: String,
    ): String? =
        if (suffix == CARD_TITLE) {
            services.texts().line(tab.title, player)
        } else {
            tab.lines.getOrNull(suffix.toIntOrNull() ?: NOT_A_TAB)?.let { key ->
                services.texts().line(key, player, tab.values(animal))
            }
        }

    private fun name(animal: Animal): String = services.species().get(animal.species)?.name ?: animal.species.path

    private companion object {
        private const val NOT_A_TAB = -1
    }
}
