package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.Material
import java.io.File

internal data class MenuLayout(
    val title: String,
    val rows: Int,
    val section: String?,
    val slots: List<Int>,
    val dataItem: Material,
    val buttons: Map<Int, MenuButton>,
)

internal data class MenuButton(
    val item: Material,
    val title: String,
    val lore: List<String>,
    val action: String,
)

internal val sections = listOf("state", "genes", "pedigree", "journal")
private val defaultMenus = listOf("card/index", "card/genes", "card/pedigree", "card/journal", "card/skins")
internal const val HOME = "card/index"
internal const val SLOTS_PER_ROW = 9

internal fun loadMenus(folder: File): Map<String, MenuLayout> {
    val root = folder.resolve("menus")
    for (id in defaultMenus) {
        val file = root.resolve("$id.yml")
        if (file.exists()) continue
        val source = checkNotNull(MenuLayout::class.java.getResourceAsStream("/menus/$id.yml"))
        file.parentFile.mkdirs()
        source.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
    }

    val layouts =
        root.walkTopDown().filter { it.isFile && it.extension == "yml" }.associate { file ->
            file.relativeTo(root).invariantSeparatorsPath.removeSuffix(".yml") to readMenu(file.path, file.readText())
        }
    layouts.forEach { (id, menu) ->
        for (button in menu.buttons.values.filter { it.action.startsWith("open:") }) {
            require(button.action.removePrefix("open:") in layouts) { "$id: unknown menu in '${button.action}'" }
        }
    }
    return layouts
}

internal fun readMenu(
    path: String,
    text: String,
): MenuLayout {
    val loaded = YamlLoader.load(path, text)
    require(loaded.diagnostics.isEmpty()) { loaded.diagnostics.joinToString { "$path: ${it.message}" } }
    val root = loaded.root as? MapNode ?: throw IllegalArgumentException("$path must contain a mapping")
    return MenuReader(path, root).read()
}

private class MenuReader(
    private val path: String,
    private val root: MapNode,
) {
    fun read(): MenuLayout {
        val rows = root.string("rows")?.toIntOrNull()?.takeIf { it in 1..6 } ?: invalid("rows must be 1..6")
        val section =
            root
                .string(
                    "section",
                )?.also { require(it in sections + "skins") { "$path: unknown section '$it'" } }
        val slots = root.strings("data-slots").map { slot(it, rows) }
        require(section == null || slots.isNotEmpty()) { "$path: a section needs data-slots" }
        val buttons =
            root.mapping("buttons")?.entries.orEmpty().map { (index, entry) ->
                val button = entry.value as? MapNode ?: invalid("button $index must be a mapping")
                slot(index, rows) to button(button)
            }
        val used = slots + buttons.map { it.first }
        require(used.size == used.distinct().size) { "$path: a slot is used more than once" }
        return MenuLayout(
            root.string("title") ?: invalid("title is required"),
            rows,
            section,
            slots,
            item(root.string("data-item") ?: "paper"),
            buttons.toMap(),
        )
    }

    private fun button(node: MapNode): MenuButton {
        val action = node.string("action") ?: "none"
        val actions = setOf("none", "close", "next", "previous", "cosmetics", "collection")
        require(action in actions || action.startsWith("open:")) {
            "$path: unknown action '$action'"
        }
        return MenuButton(
            item(node.string("item") ?: invalid("button item is required")),
            node.string("title") ?: invalid("button title is required"),
            node.strings("lore"),
            action,
        )
    }

    private fun slot(
        value: String,
        rows: Int,
    ): Int = value.toIntOrNull()?.takeIf { it in 0 until rows * SLOTS_PER_ROW } ?: invalid("invalid slot '$value'")

    private fun item(value: String): Material =
        Material.matchMaterial(value)?.takeIf { it.isItem && !it.isAir } ?: invalid("invalid item '$value'")

    private fun MapNode.string(key: String): String? =
        get(key)?.let { (it as? ScalarNode)?.value ?: invalid("$key must be a scalar") }

    private fun MapNode.mapping(key: String): MapNode? =
        get(key)?.let { it as? MapNode ?: invalid("$key must be a mapping") }

    private fun MapNode.strings(key: String): List<String> {
        val node = get(key) ?: return emptyList()
        val list = node as? ListNode ?: invalid("$key must be a list")
        return list.items.map { (it as? ScalarNode)?.value ?: invalid("$key must contain only scalars") }
    }

    private fun invalid(message: String): Nothing = throw IllegalArgumentException("$path: $message")
}
