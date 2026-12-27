package dev.roxandi.manimals.testkit

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/** The copies of the example configs that `syncExamples` keeps in the resources. */
object Fixtures {
    /** Path relative to the fixtures root, such as `species/duck.yml`, to the text of the file. */
    fun all(): Map<String, String> {
        val url = checkNotNull(Fixtures::class.java.getResource("/fixtures")) { "no fixtures on the classpath" }
        val uri = url.toURI()
        if (uri.scheme != "jar") return read(Path.of(uri))
        return FileSystems.newFileSystem(uri, emptyMap<String, Any>()).use { read(it.getPath("/fixtures")) }
    }

    private fun read(root: Path): Map<String, String> {
        check(root.isDirectory()) { "$root is not a directory" }
        return Files.walk(root).use { paths ->
            paths
                .filter { it.isRegularFile() && it.extension != "md" }
                .toList()
                .associate { root.relativize(it).invariantSeparatorsPathString to it.readText() }
                .toSortedMap()
        }
    }
}
