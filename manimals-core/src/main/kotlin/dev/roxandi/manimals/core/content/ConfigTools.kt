package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.core.behavior.coreBehaviorRegistries
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.i18n.flatten
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.species.breedFileSchema
import dev.roxandi.manimals.engine.behavior.AnyWordArg
import dev.roxandi.manimals.engine.behavior.BehaviorWord
import dev.roxandi.manimals.engine.behavior.WordArgType
import dev.roxandi.manimals.engine.behavior.WordOf
import dev.roxandi.manimals.engine.behavior.WordsListOf
import dev.roxandi.manimals.engine.behavior.WordsOf
import dev.roxandi.manimals.engine.config.IdResolver
import dev.roxandi.quill.core.JsonSchemaExporter
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SchemaRegistry
import java.io.IOException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

internal fun exportSchemas(
    root: Path,
    schemas: SchemaRegistry,
) {
    for (registry in listOf(schemas, breedFileSchema())) {
        val exporter = JsonSchemaExporter(registry)
        registry.names.sorted().forEach { name ->
            root.output(".schema/$name.json").replaceText(requireNotNull(exporter.export(name)).trimEnd() + "\n")
        }
    }
}

private fun WordArgType.describe(): String =
    when (this) {
        is WordOf -> type.name
        is WordsOf -> options.sorted().joinToString("|")
        is WordsListOf -> "[${item.describe()}]"
        AnyWordArg -> "any"
    }

private fun BehaviorWord.signature(): String {
    val parameters =
        args.fields.entries.joinToString { (key, field) ->
            val optional = if (field.required) "" else "?"
            "$key$optional: ${field.type.describe()}"
        }
    return "- `$id($parameters)`" + plugin?.let { " — requires $it" }.orEmpty()
}

internal fun exportReference(
    root: Path,
    registries: CoreRegistries,
) {
    val words = coreBehaviorRegistries(registries.behaviorStates)
    val sections =
        mapOf(
            "Mechanics" to words.mechanics,
            "Targeters" to words.targeters,
            "Events" to words.events,
            "States" to words.states,
            "Goals" to checkNotNull(words.goals),
        )
    val reference =
        buildString {
            appendLine("# MAnimals DSL")
            appendLine("\n`?` marks an optional argument. Registered words can include inactive integrations.")
            sections.forEach { (title, registry) ->
                appendLine("\n## $title\n")
                registry.ids.sorted().forEach { id ->
                    appendLine(checkNotNull(registry.find(id)).signature())
                }
            }
            appendLine("\n## Needs\n")
            registries.needs
                .all()
                .map { it.id }
                .sorted()
                .forEach { appendLine("- `$it`") }
            appendLine("\n## Stations\n")
            registries.stations
                .all()
                .map { it.id }
                .sorted()
                .forEach { appendLine("- `$it`") }
            appendLine("\n## Personality axes\n")
            registries.personalityAxes
                .all()
                .map { it.id }
                .sorted()
                .forEach { appendLine("- `$it`") }
            appendLine("\n## Emotions\n")
            registries.emotions
                .all()
                .map { it.id }
                .sorted()
                .forEach { appendLine("- `$it`") }
        }
    root.output("docs/dsl.md").replaceText(reference)
}

internal fun newSpecies(
    root: Path,
    files: Map<String, MapNode>,
    id: String,
    template: String,
) {
    require(IdResolver.resolve("$id.yml", null, null, mutableListOf()) != null) { "Invalid species id" }
    require("species/$id" !in files && "templates/$id" !in files) { "Id already loaded" }
    val parent = requireNotNull(files["templates/$template"]) { "Unknown template" }
    val body = parent["body"] as? MapNode
    val missingType = body?.get("type") == null
    val movement = (body?.get("movement") as? ScalarNode)?.value
    val type =
        when (movement) {
            "flying", "hover" -> "PARROT"
            "water" -> "COD"
            "amphibious" -> "FROG"
            else -> "COW"
        }
    val text =
        buildString {
            appendLine("$VERSION: $SPECIES_VERSION")
            appendLine("extends: [${quote(template)}]")
            appendLine("name: ${quote(id.substringAfterLast('/'))}")
            if (movement == null || missingType) {
                appendLine("body:")
                if (missingType) appendLine("  type: $type")
                if (movement == null) appendLine("  movement: ground")
            }
        }
    root.output("species/$id.yml").writeText(text, options = arrayOf(StandardOpenOption.CREATE_NEW))
}

/** Publish translations before referencing them, even if an individual source write fails. */
internal fun extractLanguage(
    root: Path,
    localization: Localization,
): Int {
    val files = DirectoryContentSource(root).files()
    val english = root.output("lang/en.yml")
    val exists = english.exists()
    val original =
        if (exists) {
            english.readText()
        } else {
            BuiltinContentSource()
                .files()
                .firstOrNull { it.path == "lang/en.yml" }
                ?.text
                .orEmpty()
        }
    val known = if (original.isBlank()) emptyMap() else flatten(requireNotNull(mapping("lang/en.yml", original)))
    val literals = LanguageLiterals(localization, known)
    val edits = linkedMapOf<ContentFile, String>()
    files.sortedBy { it.path }.forEach { file ->
        literals.extract(file)?.let { edits[file] = it }
    }
    if (edits.isEmpty()) return 0
    val additions = literals.additions
    val text =
        original + "\n" + additions.entries.joinToString("\n", postfix = "\n") { (k, v) -> "${quote(k)}: ${quote(v)}" }
    if (mapping("lang/en.yml", text)?.let { flatten(it) } != known + additions) {
        throw IOException("Cannot safely append to lang/en.yml")
    }
    val writer = ConfigFiles(root)
    if (exists) {
        writer.rewrite("lang/en.yml", original, text)
    } else {
        english.writeText(text, options = arrayOf(StandardOpenOption.CREATE_NEW))
    }
    edits.forEach { (file, updated) -> writer.rewrite(file.path, file.text, updated) }
    return additions.size
}
