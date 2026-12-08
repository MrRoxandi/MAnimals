package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.engine.config.FileOrigin
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

// What the content pipeline reads: one folder per kind of file, and files by id below it.
internal val CONTENT_CATEGORIES: List<String> = listOf("species", "templates", "behaviors", "cosmetics")

/** One content file: its kind, its id below the category, its text and where it came from. */
public data class ContentFile(
    val category: String,
    val id: String,
    val text: String,
    val origin: FileOrigin,
) {
    /** The path from the content root, used in diagnostics. */
    public val path: String get() = "$category/$id.yml"
}

/** Where the content files come from: a folder of the server, a pack, or the jar of the plugin. */
public fun interface ContentSource {
    /** Reads every file now; a file may have appeared or gone since the last call. */
    public fun files(): List<ContentFile>
}

/** The files of one folder: `<root>/<category>/<id>.yml`, ids may have subfolders. */
public class DirectoryContentSource(
    private val root: Path,
    private val origin: FileOrigin = FileOrigin.SERVER,
) : ContentSource {
    public override fun files(): List<ContentFile> {
        if (!root.isDirectory()) return emptyList()
        val result = ArrayList<ContentFile>()
        CONTENT_CATEGORIES.forEach { category ->
            val directory = root.resolve(category)
            if (!directory.isDirectory()) return@forEach
            Files.walk(directory).use { paths ->
                paths
                    .filter { it.isRegularFile() && it.fileName.toString().endsWith(".yml") }
                    .forEach { file ->
                        val id =
                            directory
                                .relativize(file)
                                .invariantSeparatorsPathString
                                .removeSuffix(".yml")
                        result += ContentFile(category, id, file.readText(), origin)
                    }
            }
        }
        return result
    }
}
