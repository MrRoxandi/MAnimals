package dev.roxandi.manimals.core.content

import java.io.IOException
import java.io.InputStream
import java.io.UncheckedIOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipInputStream
import kotlin.io.path.invariantSeparatorsPathString

private const val MAX_ENTRIES = 4096
private const val MAX_FILE = 16 * 1024 * 1024
private const val MAX_TOTAL = 64 * 1024 * 1024
private const val MAX_PATH = 512
internal const val PATCH_PARTS = 3
private val segment = Regex("[a-zA-Z0-9_.-]+")
private val device = Regex("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])")

internal fun safeName(name: String): Boolean =
    segment.matches(name) && !name.endsWith('.') && !device.matches(name.substringBefore('.'))

internal fun safePath(path: String): Boolean = path.length <= MAX_PATH && path.split('/').all(::safeName)

private fun attributes(path: Path): BasicFileAttributes {
    val type = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    if (type.isOther || type.isSymbolicLink) throw IOException("unsafe pack path $path")
    return type
}

internal fun packSources(root: Path): List<Path> {
    requireDirectory(root)
    try {
        return Files.newDirectoryStream(root).use { paths ->
            paths.filter { source ->
                val name = source.fileName.toString()
                name != ".disabled" && (attributes(source).isDirectory || name.endsWith(".zip"))
            }
        }
    } catch (e: DirectoryIteratorException) {
        throw IOException("cannot list packs", e)
    }
}

// Keep the budget across all archives. No ZIP name ever becomes an extraction path.
internal class PackFiles {
    private var remaining = MAX_TOTAL
    private var entries = MAX_ENTRIES

    fun read(source: Path): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        val type = attributes(source)
        when {
            type.isDirectory -> readDirectory(source, result)
            type.isRegularFile && source.toString().endsWith(".zip") -> readZip(source, result)
            else -> throw IOException("unsafe pack source $source")
        }
        return result
    }

    private fun readDirectory(
        source: Path,
        result: MutableMap<String, ByteArray>,
    ) {
        try {
            Files.walk(source).use { paths ->
                paths.skip(1).forEach { path ->
                    val name = source.relativize(path).invariantSeparatorsPathString
                    checkEntry(name)
                    if (!attributes(path).isRegularFile) return@forEach
                    result[name] = Files.newInputStream(path, NOFOLLOW_LINKS).use(::bytes)
                }
            }
        } catch (e: UncheckedIOException) {
            throw IOException("cannot read $source", e)
        }
    }

    private fun readZip(
        source: Path,
        result: MutableMap<String, ByteArray>,
    ) {
        try {
            ZipInputStream(Files.newInputStream(source, NOFOLLOW_LINKS)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    checkEntry(entry.name.removeSuffix("/"))
                    val data = bytes(zip)
                    if (!entry.isDirectory && result.put(entry.name, data) != null) {
                        throw IOException("duplicate ZIP entry ${entry.name}")
                    }
                }
            }
        } catch (e: IllegalArgumentException) {
            throw IOException("invalid ZIP entry in $source", e)
        }
    }

    private fun checkEntry(name: String) {
        if (--entries < 0 || !safePath(name)) throw IOException("unsafe path or too many pack entries: $name")
    }

    private fun bytes(input: InputStream): ByteArray {
        val limit = minOf(MAX_FILE, remaining)
        val data = input.readNBytes(limit + 1)
        if (data.size > limit) throw IOException("pack size limit exceeded")
        remaining -= data.size
        return data
    }
}

private fun requireDirectory(path: Path) {
    if (!attributes(path).isDirectory) throw IOException("unsafe directory $path")
}

private fun directory(
    parent: Path,
    name: String,
): Path {
    val child = parent.resolve(name)
    if (Files.notExists(child, NOFOLLOW_LINKS)) Files.createDirectory(child)
    requireDirectory(child)
    return child
}

internal class PackAsset(
    private val path: String,
    private val data: ByteArray,
) {
    fun install(plugins: Path) {
        val parts = path.split('/')
        val parent = parts.dropLast(1).fold(plugins, ::directory)
        val file = parent.resolve(parts.last())
        try {
            Files.write(file, data, CREATE_NEW)
        } catch (existing: FileAlreadyExistsException) {
            if (!attributes(file).isRegularFile) throw existing
        }
    }
}

internal fun disabled(
    root: Path,
    id: String,
): Boolean {
    val folder = root.resolve(".disabled")
    if (Files.notExists(folder, NOFOLLOW_LINKS)) return false
    requireDirectory(folder)
    val marker = folder.resolve(id)
    val present = !Files.notExists(marker, NOFOLLOW_LINKS)
    if (present) {
        val attrs = attributes(marker)
        if (!attrs.isRegularFile || attrs.size() != 0L) throw IOException("invalid pack marker $marker")
    }
    return present
}

internal fun setEnabled(
    root: Path,
    id: String,
    enabled: Boolean,
) {
    if (disabled(root, id) != enabled) return
    val marker = directory(root, ".disabled").resolve(id)
    if (enabled) Files.delete(marker) else Files.createFile(marker)
}
