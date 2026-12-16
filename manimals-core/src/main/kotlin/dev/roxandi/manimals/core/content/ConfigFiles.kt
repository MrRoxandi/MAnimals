package dev.roxandi.manimals.core.content

import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.YamlLoader
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Clock
import java.time.LocalDate
import kotlin.io.path.readText
import kotlin.io.path.writeText

internal const val VERSION = "config-version"

internal fun Path.output(relative: String): Path {
    val target = resolve(relative)
    require(target.normalize().startsWith(normalize())) { "Invalid output path" }
    var part = this
    for (segment in relativize(target)) {
        part = part.resolve(segment)
        if (Files.isSymbolicLink(part)) throw IOException("Symbolic link: $part")
    }
    Files.createDirectories(target.parent)
    return target
}

internal fun Path.replaceText(text: String) {
    val temp = Files.createTempFile(parent, "manimals-", ".tmp")
    try {
        temp.writeText(text)
        Files.move(temp, this, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

/** One dated backup tree per operation, including the category so equal basenames cannot collide. */
internal class ConfigFiles(
    private val root: Path,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val pending = mutableListOf<() -> Unit>()
    private val backup by lazy {
        val directory = root.output(".backup/original").parent
        Files.createTempDirectory(directory, "${LocalDate.now(clock)}-")
    }

    fun rewrite(
        path: String,
        original: String,
        text: String,
    ) {
        val file = root.output(path)
        if (file.readText() != original) throw IOException("$path changed during editing")
        backup.output(path).writeText(original, options = arrayOf(StandardOpenOption.CREATE_NEW))
        file.replaceText(text)
    }

    fun save() = pending.forEach { it() }

    fun plan(file: ContentFile): ContentFile {
        if (file.origin != FileOrigin.SERVER || file.extension != "yml") return file
        return mapping(file.path, file.text)?.let { plan(file, it) } ?: file
    }

    private fun plan(
        file: ContentFile,
        tree: MapNode,
    ): ContentFile {
        val species = file.category == "species" || file.category == "templates"
        val current = if (species) SPECIES_VERSION else 1
        val version = tree[VERSION]
        val number = (version as? ScalarNode)?.takeIf { it.type == ScalarType.INT }?.value?.toIntOrNull()
        if (version != null && (number == null || number !in 1..current)) {
            throw IOException("${file.path}: unsupported $VERSION (expected 1..$current)")
        }
        return if (number == current) {
            file
        } else {
            val updated = if (species) migrateSpecies(tree) else tree
            upgrade(file, tree, updated, current)
        }
    }

    private fun upgrade(
        file: ContentFile,
        tree: MapNode,
        updated: MapNode,
        current: Int,
    ): ContentFile {
        val text = updateYaml(file.text, tree, updated, current)
        val checked = mapping(file.path, text)
        if (checked == null || (checked[VERSION] as? ScalarNode)?.value != current.toString() ||
            checked.content() != updated.content()
        ) {
            throw IOException("${file.path}: migration did not round trip")
        }
        pending += { rewrite(file.path, file.text, text) }
        return file.copy(text = text)
    }
}

internal fun mapping(
    path: String,
    text: String,
): MapNode? {
    val loaded = YamlLoader.load(path, text)
    return (loaded.root as? MapNode)?.takeUnless { loaded.diagnostics.any { it.severity == Severity.ERROR } }
}

private fun RawNode.content(): Any =
    when (this) {
        is MapNode -> entries.filterKeys { it != VERSION }.mapValues { it.value.value.content() }
        is ListNode -> items.map { it.content() }
        is ScalarNode -> type to value
    }

internal fun quote(value: String): String = "'${value.replace("'", "''")}'"

// Edit only the scalars selected by the migration. Re-serializing whole lists loses inline comments.
private fun updateYaml(
    text: String,
    before: MapNode,
    after: MapNode,
    version: Int,
): String {
    val replacements = mutableMapOf<ScalarNode, String>()

    fun collect(
        old: RawNode,
        new: RawNode,
    ) {
        if (old === new) return
        when (old) {
            is MapNode -> {
                val changed = (new as MapNode).entries
                old.entries.forEach { (key, entry) -> collect(entry.value, changed.getValue(key).value) }
            }

            is ListNode -> {
                old.items.forEachIndexed { index, item -> collect(item, (new as ListNode).items[index]) }
            }

            is ScalarNode -> {
                replacements[old] = quote((new as ScalarNode).value)
            }
        }
    }
    collect(before, after)
    val existing = before[VERSION] as? ScalarNode
    if (existing != null) replacements[existing] = version.toString()
    val edited = editScalars(text, replacements)
    if (existing != null) return edited
    val start = edited.offset(before.pos.line, before.pos.column)
    val newline = if ("\r\n" in text) "\r\n" else "\n"
    val prefix = "$VERSION: $version"
    return if (edited[start] == '{') {
        edited.replaceRange(start, start + 1, "{$prefix, ")
    } else {
        edited.replaceRange(start, start, prefix + newline + " ".repeat(before.pos.column - 1))
    }
}

private fun String.offset(
    line: Int,
    column: Int,
): Int {
    var start = 0
    repeat(line - 1) { start = indexOf('\n', start) + 1 }
    return Character.offsetByCodePoints(this, start, column - 1)
}

internal fun editScalars(
    text: String,
    replacements: Map<ScalarNode, String>,
): String {
    val result = StringBuilder(text)
    val edits = replacements.entries.sortedWith(compareBy({ it.key.pos.line }, { it.key.pos.column }))
    edits.asReversed().forEach { (node, replacement) ->
        val start = text.offset(node.pos.line, node.pos.column)
        val token =
            when (text[start]) {
                '\'' -> quote(node.value)
                '"' -> '"' + node.value.replace("\\", """\\""").replace("\"", """\"""") + '"'
                else -> node.value
            }
        if (!text.startsWith(token, start)) throw IOException("${node.pos}: cannot safely edit this scalar")
        result.replace(start, start + token.length, replacement)
    }
    return result.toString()
}
