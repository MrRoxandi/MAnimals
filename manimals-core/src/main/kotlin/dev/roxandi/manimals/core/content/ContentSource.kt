package dev.roxandi.manimals.core.content

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

// What the content pipeline reads: one folder per kind of file, and files by id below it.
internal val CONTENT_CATEGORIES: List<String> =
    listOf(
        "species",
        "breeds",
        "variants",
        "animations",
        "templates",
        "behaviors",
        "cosmetics",
        "tags",
        "lang",
        "profiles",
        "populations",
    )

/** Where a config file comes from. */
enum class FileOrigin {
    /** Shipped in the jar of the plugin. */
    BUILTIN,

    /** A file of a content pack. */
    PACK,

    /** Written or replaced by the server owner: packs never change it. */
    SERVER,
}

private val YAML_EXTENSIONS = setOf("yml", "yaml")

// `curves.yml` lies in the content root, outside of any category.
private const val CURVES_ID = "curves"

/** One content file: its kind (empty for `curves.yml`), its id below the category, its text and where it came from. */
public data class ContentFile(
    val category: String,
    val id: String,
    val text: String,
    val origin: FileOrigin,
    /** Only `yml` files are read; another spelling is kept to be reported. */
    val extension: String = "yml",
) {
    /** The path from the content root, used in diagnostics. */
    public val path: String
        get() {
            val prefix = if (origin == FileOrigin.PACK && ':' in id) "packs/${id.substringBefore(':')}/" else ""
            val folder = if (category.isEmpty()) "" else "$category/"
            val local = if (prefix.isEmpty()) id else id.substringAfter(':')
            return "$prefix$folder$local.$extension"
        }
}

/** Where the content files come from: a folder of the server, a pack, or the jar of the plugin. */
public fun interface ContentSource {
    /** Reads every file now; a file may have appeared or gone since the last call. */
    public fun files(): List<ContentFile>
}

/** The files of one folder: `<root>/curves.yml` and `<root>/<category>/<id>.yml`, ids may have subfolders. */
public class DirectoryContentSource(
    private val root: Path,
    private val origin: FileOrigin = FileOrigin.SERVER,
) : ContentSource {
    public override fun files(): List<ContentFile> {
        if (!root.isDirectory()) return emptyList()
        val result = ArrayList<ContentFile>()
        YAML_EXTENSIONS.forEach { extension ->
            val file = root.resolve("$CURVES_ID.$extension")
            if (file.isRegularFile()) result += ContentFile("", CURVES_ID, file.readText(), origin, extension)
        }
        CONTENT_CATEGORIES.forEach { category ->
            val directory = root.resolve(category)
            if (!directory.isDirectory()) return@forEach
            Files.walk(directory).use { paths ->
                paths
                    .filter { it.isRegularFile() && it.extension.lowercase() in YAML_EXTENSIONS }
                    .forEach { file ->
                        val id =
                            directory
                                .relativize(file)
                                .invariantSeparatorsPathString
                                .removeSuffix(".${file.extension}")
                        result += ContentFile(category, id, file.readText(), origin, file.extension)
                    }
            }
        }
        return result
    }
}
