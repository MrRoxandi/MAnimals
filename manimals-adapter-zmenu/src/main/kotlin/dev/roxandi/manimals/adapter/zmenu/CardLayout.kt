package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.GuiTab

/** The file name of the card; zMenu names an inventory after its file. */
internal const val CARD: String = "card"

// The slots of the card and the placeholder of its title.
private const val CARD_SIZE = 27
internal const val CARD_TITLE = "title"

/** The tabs of a card in the order of its buttons: by slot, by id on a tie. */
internal fun sortedTabs(tabs: Collection<GuiTab>): List<GuiTab> =
    tabs.sortedWith(compareBy({ it.slot }, { it.id.toString() }))

/**
 * The card as the inventory of zMenu (P2-08): one button per tab at its slot, the lines of the tab as the lore of the
 * button, and the `view-requirement` of the permission of the tab, so zMenu itself keeps a tab from a player without
 * it. The lore names `%zmenu_manimals_<tab>_<line>%`, which [OpenCards] answers for the player who opened the card.
 * A button is of type `NONE`, so a click does nothing and takes no item.
 */
internal fun cardYaml(tabs: Collection<GuiTab>): String =
    buildString {
        appendLine("size: $CARD_SIZE")
        appendLine("name: \"%zmenu_manimals_$CARD_TITLE%\"")
        appendLine("items:")
        sortedTabs(tabs).forEachIndexed { index, tab ->
            appendLine("  tab$index:")
            appendLine("    slot: ${tab.slot}")
            tab.permission?.let { permission ->
                appendLine("    view-requirement:")
                appendLine("      requirements:")
                appendLine("        - type: permission")
                appendLine("          permission: \"$permission\"")
            }
            appendLine("    item:")
            appendLine("      material: \"${tab.icon}\"")
            appendLine("      name: \"%zmenu_manimals_${index}_$CARD_TITLE%\"")
            appendLine("      lore:")
            tab.lines.indices.forEach { line -> appendLine("        - \"%zmenu_manimals_${index}_$line%\"") }
            appendLine("    type: NONE")
        }
    }
